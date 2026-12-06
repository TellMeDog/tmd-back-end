import argparse
import csv
from decimal import Decimal, InvalidOperation
from pathlib import Path


POLICY_COLUMNS = [
    "access_scope", "all_breeds_allowed", "dangerous_breed_allowed",
    "dangerous_breed_allowed_condition", "max_weight_kg", "weight_limit_type",
    "leash_required", "muzzle_required", "kennel_required",
    "advance_inquiry_required", "max_pet_count", "default_policy",
]
NUMERIC_COLUMNS = {
    "all_breeds_allowed", "dangerous_breed_allowed", "max_weight_kg", "leash_required",
    "muzzle_required", "kennel_required", "advance_inquiry_required", "max_pet_count",
}


def sql_value(column, value):
    if value is None or str(value).strip().lower() in {"", "null"}:
        return "NULL"
    value = str(value).strip()
    if column in NUMERIC_COLUMNS:
        if column not in {"max_weight_kg", "max_pet_count"}:
            normalized = {"true": "1", "false": "0", "1": "1", "0": "0"}.get(value.lower())
            if normalized is None:
                raise ValueError(f"Invalid Boolean: {column}={value}")
            return normalized
        try:
            number = Decimal(value)
        except InvalidOperation as error:
            raise ValueError(f"Invalid number: {column}={value}") from error
        if not number.is_finite() or number <= 0 or (column == "max_pet_count" and number != number.to_integral_value()):
            raise ValueError(f"Invalid positive number: {column}={value}")
        return format(number, "f")
    allowed = {"access_scope": {"ALL", "PARTIAL", "NONE", "UNKNOWN"},
               "weight_limit_type": {"LESS_THAN", "LESS_THAN_OR_EQUAL", "UNKNOWN"},
               "default_policy": {"YELLOW"}}
    if column in allowed and value not in allowed[column]:
        raise ValueError(f"Invalid enum: {column}={value}")
    return f"CONVERT(0x{str(value).encode('utf-8').hex()} USING utf8mb4)"


def build_sql(rows):
    review_ids = [int(row.get("review_id") or 0) for row in rows]
    if not rows or any(value <= 0 for value in review_ids) or len(review_ids) != len(set(review_ids)):
        raise ValueError("검토 CSV에는 고유한 review_id가 필요합니다.")

    statements = ["SET NAMES utf8mb4;", "START TRANSACTION;"]
    for row in rows:
        resolution = row.get("resolution", "").strip().upper()
        if resolution not in {"APPLY", "KEEP"}:
            raise ValueError(f"review_id={row['review_id']}: resolution은 APPLY 또는 KEEP이어야 합니다.")
        review_id = int(row["review_id"])
        source_version = row.get("source_modified_time", "").strip()
        if not source_version:
            raise ValueError(f"review_id={review_id}: source_modified_time is required")
        assignments = []
        if resolution == "APPLY":
            if any(column not in row for column in POLICY_COLUMNS):
                raise ValueError(f"review_id={review_id}: all policy columns are required for APPLY")
            if row["access_scope"] not in {"ALL", "PARTIAL", "NONE", "UNKNOWN"}:
                raise ValueError("access_scope is required")
            if sql_value("dangerous_breed_allowed_condition", row["dangerous_breed_allowed_condition"]) != "NULL" \
                and sql_value("dangerous_breed_allowed", row["dangerous_breed_allowed"]) != "1":
                raise ValueError("A dangerous breed condition requires dangerous_breed_allowed=true")
            if row["access_scope"] == "NONE" and sql_value("default_policy", row["default_policy"]) != "NULL":
                raise ValueError("A denied policy cannot have default_policy")
            assignments = [
                f"p.{column} = {sql_value(column, row.get(column))}" for column in POLICY_COLUMNS
            ]
        note = row.get("review_note", "")
        note_sql = f"CONVERT(0x{note.encode('utf-8').hex()} USING utf8mb4)" if note else "NULL"
        statements.append(
            "UPDATE place_pet_policy p JOIN place_pet_policy_review r ON r.place_id=p.place_id "
            "JOIN place s ON s.id=r.place_id "
            "SET " + ", ".join([*assignments, "p.review_pending=0", "p.policy_origin='MANUAL'", "p.version=p.version+1",
                "r.status='RESOLVED'", "r.resolved_at=NOW(6)",
                f"r.review_reasons=CONCAT(r.review_reasons, IF({note_sql} IS NULL, '', CONCAT(' | note: ', {note_sql})))"])
            + f" WHERE r.id={review_id} AND r.status='PENDING' "
            + f"AND r.source_modified_time={sql_value('source_version', source_version)} "
            + "AND r.source_modified_time=COALESCE(s.modified_time, 'UNKNOWN');"
        )
    statements.extend(["COMMIT;", "SELECT COUNT(*) AS pending_reviews FROM place_pet_policy_review WHERE status='PENDING';"])
    return "\n".join(statements) + "\n"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--reviewed-csv", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    with args.reviewed_csv.open(encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source))
    sql = build_sql(rows)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(sql, encoding="utf-8", newline="\n")
    print(f"Resolution SQL generated: {args.output} ({len(rows)} rows)")


if __name__ == "__main__":
    main()
