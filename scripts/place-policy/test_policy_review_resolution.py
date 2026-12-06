import importlib.util
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("build_policy_review_resolution_import.py")
SPEC = importlib.util.spec_from_file_location("review_resolution", MODULE_PATH)
REVIEW = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(REVIEW)


def review_row(**values):
    row = {column: "" for column in REVIEW.POLICY_COLUMNS}
    row.update(review_id="1", source_modified_time="20261201000000", resolution="APPLY",
               access_scope="ALL", weight_limit_type="UNKNOWN")
    row.update(values)
    return row


class PolicyReviewResolutionTest(unittest.TestCase):
    def test_apply_stamps_manual_origin_and_resolves_atomically_with_version_guard(self):
        sql = REVIEW.build_sql([review_row(leash_required="true", max_weight_kg="10.5")])
        self.assertIn("p.policy_origin='MANUAL'", sql)
        self.assertIn("p.version=p.version+1", sql)
        self.assertIn("p.leash_required = 1", sql)
        self.assertIn("p.max_weight_kg = 10.5", sql)
        self.assertIn("r.source_modified_time=COALESCE(s.modified_time, 'UNKNOWN')", sql)
        self.assertIn("r.status='PENDING'", sql)
        self.assertIn("r.status='RESOLVED'", sql)
        self.assertEqual(1, sql.count("UPDATE "))

    def test_keep_protects_existing_policy_without_changing_policy_values(self):
        sql = REVIEW.build_sql([review_row(resolution="KEEP")])
        self.assertIn("p.policy_origin='MANUAL'", sql)
        self.assertIn("p.review_pending=0", sql)
        self.assertNotIn("p.access_scope =", sql)

    def test_null_values_from_json_export_are_sql_nulls(self):
        self.assertEqual("NULL", REVIEW.sql_value("max_weight_kg", "null"))
        self.assertEqual("NULL", REVIEW.sql_value("leash_required", "null"))

    def test_invalid_or_incomplete_reviews_are_rejected(self):
        invalid = [review_row(source_modified_time=""), review_row(review_id="0"),
                   review_row(resolution="AUTO"), review_row(access_scope="INVALID"),
                   review_row(dangerous_breed_allowed="false", dangerous_breed_allowed_condition="MUZZLE"),
                   review_row(access_scope="NONE", default_policy="YELLOW")]
        incomplete = review_row()
        del incomplete["leash_required"]
        invalid.append(incomplete)
        for row in invalid:
            with self.subTest(row=row), self.assertRaises(ValueError):
                REVIEW.build_sql([row])
        with self.assertRaises(ValueError):
            REVIEW.build_sql([review_row(review_id="1"), review_row(review_id="01")])

    def test_invalid_numbers_and_sql_injection_are_rejected(self):
        for value in ["1; DROP TABLE place", "NaN", "Infinity", "-1", "0"]:
            with self.subTest(value=value), self.assertRaises(ValueError):
                REVIEW.sql_value("max_weight_kg", value)
        with self.assertRaises(ValueError):
            REVIEW.sql_value("max_pet_count", "1.5")
        with self.assertRaises(ValueError):
            REVIEW.sql_value("leash_required", "2")

    def test_review_notes_are_hex_encoded(self):
        sql = REVIEW.build_sql([review_row(review_note="'; DROP TABLE place; --")])
        self.assertNotIn("DROP TABLE", sql)


if __name__ == "__main__":
    unittest.main()
