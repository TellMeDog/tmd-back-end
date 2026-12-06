# TMD Backend - AGENTS.md

## 1. 프로젝트 개요

이 프로젝트는 사용자가 반려동물과 함께 방문할 장소를 검색하고, 장소의 반려동물 출입 정책과 사용자의 반려견 정보를 비교해 입장 가능성을 안내하는 백엔드 서버다.

주요 기술 스택:

* Java 21
* Spring Boot 4.1
* Spring Data JPA / QueryDSL
* MySQL / Redis
* Tour API / 동물병원 공공 API
* Python 정책 생성 스크립트
* Docker Compose / Railway
* Cloudflare R2
* ShedLock

### LLM 사용 여부

현재 운영 정책 생성 흐름에서는 LLM을 사용하지 않는다.

과거 `Spring AI`, NVIDIA Build API, DeepSeek 분석의 의존성, 설정, 구현과 `/admin/seed/analyze`는 제거했다. 새 기능에서 복원하거나 확장하지 않는다.

`PetPolicyAnalysis`, `AccessScope`, `WeightLimitType`은 `domain.place.policy` 패키지에서 규칙 기반 분류 결과를 전달한다.

---

## 2. 핵심 도메인

### Place

장소 정보를 저장한다. Tour API 장소와 동물병원 공공 API 장소가 함께 저장되며 `PlaceSource`로 출처를 구분한다.

주요 식별자:

* `id`: 내부 DB PK
* `contentId`: 외부 원천의 장소 식별자이며 DB에서 유일해야 한다.

주요 동기화 필드:

* `source`: `TOUR_API`, `ANIMAL_HOSPITAL`
* `active`: 외부 원천에서 현재 유효한 장소인지 표시
* `modifiedTime`: 외부 원천의 수정 버전
* `petInfoSyncedModifiedTime`: 마지막으로 반려동물 상세 정책을 동기화한 장소 버전

외부 응답의 JSON 이름과 Java 필드명이 다른 항목의 Jackson 매핑을 반드시 확인한다.

```text
firstimage  -> firstImage
firstimage2 -> firstImage2
zipcode     -> zipCode
```

좌표와 숫자 문자열은 null, 빈 문자열, 잘못된 값을 포함할 수 있으므로 직접 `parseDouble`하지 않는다.

### PlacePetInfo

Tour API `/detailPetTour2`의 반려동물 정책 원문을 저장한다.

```text
Place 1 : 1 PlacePetInfo
```

`contentId`를 중복 저장하지 않고 다음처럼 연관관계를 통해 접근한다.

```java
placePetInfo.getPlace().getContentId()
```

원문 필드:

* `acmpyTypeCd`
* `acmpyPsblCpam`
* `acmpyNeedMtr`
* `relaAcdntRiskMtr`
* `relaPosesFclty`
* `relaFrnshPrdlst`
* `relaPurcPrdlst`
* `relaRntlPrdlst`
* `etcAcmpyInfo`

긴 원문이 들어오는 필드는 `TEXT` 저장을 유지한다.

### PetInfoStatus

현재 상태는 다음 두 가지다.

* `SUCCESS`: 정책 원문을 수집함
* `NO_DATA`: API 조회는 완료했지만 정책 데이터가 없음

`NO_DATA`도 `PlacePetInfo` 행을 저장한다. 따라서 미수집 여부는 정책 컬럼의 null 여부가 아니라 `PlacePetInfo`의 존재 여부 또는 `petInfoSyncedModifiedTime`으로 판단한다.

### PlacePetPolicy

규칙 기반으로 정형화한 최종 정책이다. `MarkerColorService`가 반려견 정보와 이 정책을 비교한다.

Boolean 정책 필드는 삼상 상태를 가진다.

* `true`: 원문에 명시적으로 해당함
* `false`: 원문에 명시적으로 해당하지 않음
* `null`: 원문만으로 알 수 없음

정보가 없다는 이유로 `false` 또는 허용으로 추측하지 않는다.

주요 열거형:

* `AccessScope`: `ALL`, `PARTIAL`, `NONE`, `UNKNOWN`
* `WeightLimitType`: `LESS_THAN`, `LESS_THAN_OR_EQUAL`, `UNKNOWN`

`reviewPending=true`는 자동 분류 결과에 사람의 검토가 필요함을 뜻한다. 검토가 필요한 기존 정책은 자동으로 덮어쓰지 않는다.

`policyOrigin=AUTO`이면서 검토 대기 중이 아닌 정책만 자동 갱신한다. `MANUAL`, 출처 미확인(`NULL`), 검토 대기 정책은 결과가 명확해도 보존하고 제안만 저장한다. 기존 정책의 출처를 일괄 `AUTO`로 바꾸지 않는다.

`version`은 낙관적 잠금용 값이다. 직접 SQL로 정책을 검토·수정할 때도 `policy_origin='MANUAL'`, `version=version+1`을 함께 반영해야 한다.

### PlacePetPolicyReview

운영 동기화 중 모순, 모호한 체중 경계, 여러 제한값 등 자동 확정하기 어려운 정책을 저장한다.

동일한 `place_id + source_modified_time`에 대해 검토 요청을 중복 생성하지 않는다. 상태는 `PENDING`, `RESOLVED`로 관리한다.

---

## 3. 정책 생성 방식

정책 생성에는 서로 다른 실행 환경을 위한 두 개의 규칙 구현이 있다.

1. 초기 구축 및 대량 재생성: Python `scripts/place-policy/generate_policy.py`
2. 운영 중 신규/변경 장소 동기화: Java `PlacePetPolicyClassifier`

두 구현 모두 LLM이 아닌 명시적 정규식과 결정 규칙을 사용한다. 정책 규칙을 변경할 때는 Python과 Java 구현의 의미가 어긋나지 않는지 확인하고 양쪽 테스트를 함께 수정한다.

공통 회귀 데이터는 `src/test/resources/policy/golden-cases.json`이다. 두 테스트가 모든 정책 필드와 검토·조건부 사유를 같은 기대값과 비교한다. 규칙 변경 시 이 파일의 경계 사례도 추가한다.

### 공통 분류 원칙

* 입력된 Tour API 원문만 근거로 판단한다.
* 명확하지 않은 값은 추측하지 않고 `null` 또는 `UNKNOWN`으로 둔다.
* `전 견종`과 `맹견` 허용 여부를 별도로 판단한다.
* `미만`과 `이하`를 구분한다.
* 장비의 무게 설명을 입장 체중 제한으로 오인하지 않는다.
* 맹견 전용 입마개 조건을 모든 반려견의 입마개 필수 조건으로 확대하지 않는다.
* 일부 구역, 사전 문의, 데이터로 비교할 수 없는 조건은 조건부 판단 사유로 남긴다.
* 상충하거나 모호한 원문은 임의 확정하지 않고 검토 대상으로 보낸다.
* `NO_DATA`는 `AccessScope.UNKNOWN`이며 입장 가능으로 간주하지 않는다.

---

## 4. 오프라인 정책 생성 스크립트

기본 실행 진입점:

```powershell
scripts/place-policy/run.ps1
```

Windows 명령 프롬프트용 진입점:

```text
scripts/place-policy/run.cmd
```

기본 흐름:

```text
로컬 Docker MySQL
  -> export_place_pet_info.ps1
  -> .policy-work/place_pet_info.jsonl
  -> generate_policy.py
  -> exports/place_pet_policy.csv
  -> exports/place_pet_policy_review.csv
```

`.policy-work/`와 `exports/`는 생성 산출물 디렉터리다. 민감하거나 환경별인 데이터를 소스에 커밋하지 않는다.

### 증분 실행

기본 실행은 기존 `place_pet_policy.csv`와 검토 CSV가 있으면 이를 읽어 수동 수정 정책을 보존한다.

* 신규 원문: 새 정책 생성
* 원문 불변: 기존 정책과 검토 메타데이터 유지
* 원문 변경: 기존 정책을 유지하고 새 제안값을 검토 CSV에 기록
* 원문 누락: 기존 정책을 유지하고 `SOURCE_MISSING` 검토 대상으로 기록

`--full`은 기존 정책을 무시하고 전체 정책을 다시 생성하는 명시적인 파괴적 옵션이다. 사용 전에 기존 CSV를 보존하고 결과 건수와 검토 대상을 확인한다.

스크립트는 다음을 검증한다.

* 입력 `place_id` 누락 및 중복
* 허용된 enum 값
* nullable Boolean 표현
* 맹견 허용 여부와 조건의 모순
* 확정 출입 불가 정책과 기본 조건부 정책의 모순
* 정책 CSV와 검토 CSV의 행 수 일치

CSV는 임시 파일에 쓴 뒤 원자적으로 교체한다. Excel 수식 주입 위험이 있는 원문은 안전하게 이스케이프한다.

### Railway 반영

로컬 DB의 `Place.id`와 Railway DB의 `Place.id`가 같다고 가정하지 않는다. 원격 반영 SQL은 `contentId`로 Railway의 장소를 다시 찾아 관계를 연결해야 한다.

관련 스크립트:

* `build_railway_incremental_import.py`: 원격에 없는 원문/정책만 추가하는 SQL 생성
* `export_railway_policy_reviews.ps1`: 운영 DB의 검토 대기 정책 추출
* `build_policy_review_resolution_import.py`: 검토 결과를 적용하는 트랜잭션 SQL 생성
* `railway_sync_schema.sql`: 현재 운영 동기화에 필요한 보조 스키마

Flyway는 사용하지 않는다. 정책 보호 변경에는 `policy_origin VARCHAR(32) NULL`, `version BIGINT NOT NULL DEFAULT 0`이 필요하다. 수동 DDL 환경은 운영 DB 백업 후 해당 컬럼 추가 블록을 먼저 적용한다.

검토 결과 SQL은 검토 버전이 현재 장소 버전과 일치하고 `PENDING`일 때만 적용한다. `APPLY`와 `KEEP`는 모두 정책을 `MANUAL`로 보호하며, 정책 변경과 검토 완료를 한 SQL 문으로 처리한다. 구버전 검토 SQL을 재사용하지 않는다.

원격 반영 전후에 반드시 다음을 확인한다.

* 대상 건수
* `contentId` 매핑 실패 건수
* 중복 정책 건수
* orphan `PlacePetInfo` / `PlacePetPolicy` 건수
* `PENDING` 검토 건수

---

## 5. 운영 Tour API 동기화

현재 운영 동기화 진입점은 `TourApiSyncService.synchronize()`다.

```text
petTourSyncList2 전체 snapshot
  -> PlaceSnapshotProcessor
  -> 생성/수정/재활성화/비활성화 반영
  -> 상세 정책 동기화 대상 조회
  -> detailPetTour2
  -> PlacePetInfo 갱신
  -> PlacePetPolicyClassifier
  -> PlacePetPolicy 갱신 또는 PlacePetPolicyReview 생성
```

### Snapshot 원칙

* 전체 응답이 비어 있으면 기존 장소를 비활성화하지 않고 실패시킨다.
* `contentId` 누락 또는 중복 응답은 실패시킨다.
* snapshot에서 사라진 Tour API 장소는 삭제하지 않고 `active=false`로 둔다.
* 재등장한 장소는 활성화하고 상세 정책 재동기화 대상으로 만든다.
* 신규 장소, 아직 처리하지 않은 장소와 `modifiedTime`이 변경된 장소만 상세 정책을 다시 조회한다.
* 동물병원 장소는 Tour API snapshot 비활성화 대상에 포함하지 않는다.

### 상세 정책 처리 원칙

장소별 상세 처리는 `REQUIRES_NEW` 트랜잭션을 사용한다.

* 한 장소의 실패가 이미 성공한 장소의 저장을 롤백하지 않아야 한다.
* 429가 발생하면 현재 실행의 상세 수집을 중단하고 다음 실행에서 이어서 처리한다.
* 그 밖의 개별 장소 오류는 기록하고 다음 장소를 처리한다.
* 성공적으로 원문과 정책을 처리한 후에만 `petInfoSyncedModifiedTime`을 갱신한다.
* 검토가 필요한데 기존 정책이 있으면 기존 정책 필드를 유지하고 `reviewPending`만 설정한다.
* 수동·출처 미확인·검토 대기 정책은 명확한 분류 결과에도 자동 갱신하지 않는다.
* 동일 원천 버전의 검토 요청은 중복 저장하지 않는다.

호출 제한은 설정의 `tourapi.sync.detail-limit`으로 제어한다. 코드에 새 호출 한도를 하드코딩하지 않는다.

---

## 6. 카테고리 및 동물병원 동기화

### Tour API 카테고리

`TourCategorySyncService`가 전체 카테고리 snapshot을 반영한다. 완료 후 `placeCategories` 캐시를 비운다.

### 동물병원

`AnimalHospitalSyncService`가 공공 API snapshot을 반영한다. 동물병원은 `PlaceSource.ANIMAL_HOSPITAL`로 저장하며 Tour API 장소와 별도로 동기화한다.

동물병원 API의 빈 응답, 좌표 변환 실패, 중복 식별자와 영업 상태 변경을 고려한다. 다른 출처의 장소를 잘못 비활성화하거나 덮어쓰지 않는다.

---

## 7. 스케줄링과 단발 실행

모든 동기화는 기본적으로 비활성화되어 있으며 설정으로 명시적으로 켠다.

| 작업 | 활성화 설정 | 기본 스케줄 | 단발 실행 설정 |
|---|---|---|---|
| Tour API 장소/정책 | `tourapi.sync.enabled` | 매일 05:00 KST | `tourapi.sync.run-once` |
| Tour API 카테고리 | `tourapi.category-sync.enabled` | 매주 일요일 04:30 KST | `tourapi.category-sync.run-once` |
| 동물병원 | `animal-hospital.sync.enabled` | 매일 05:30 KST | `animal-hospital.sync.run-once` |

스케줄 작업은 Redis 기반 ShedLock으로 중복 실행을 막는다. `lockAtMostFor` 안에 작업이 끝난다는 가정이 실제 처리 시간과 맞는지 확인한다.

단발 실행 Runner는 작업 완료 후 애플리케이션을 종료한다. 웹 서버와 같은 인스턴스에서 실수로 `run-once=true`를 켜지 않는다.

수동 레거시 시딩 API는 `seed.manual.enabled=false`가 기본이다. 운영 정책 동기화 수단으로 사용하지 않는다.

---

## 8. MarkerColor 판정

현재 사용자 안내 값:

* `GREEN`: 알려진 정책상 입장 가능
* `YELLOW`: 일부 구역, 사전 문의, 수동 검토 대기 등 추가 확인 필요
* `GREY`: 반려견 또는 정책 정보 부족
* `RED`: 출입 불가이거나 알려진 필수 조건 위반

판정 시 주의사항:

* 정책 부재와 `AccessScope.UNKNOWN`은 `GREY`다.
* 동물병원은 반려견 정보가 있으면 현재 `GREEN`으로 처리한다.
* `LESS_THAN`과 `LESS_THAN_OR_EQUAL`의 경계를 정확히 지킨다.
* 알 수 없는 조건은 위반으로 단정하지 않는다.
* `reviewPending`, `defaultPolicy=YELLOW`, `PARTIAL`, 사전 문의는 `YELLOW` 사유다.

판정 규칙을 변경하면 `MarkerColorServiceTest`, 정책 분류 테스트와 API 응답 테스트를 함께 수정한다.

---

## 9. QueryDSL / Spring Data 원칙

단순 조회와 기본 페이징은 Spring Data JPA로 해결한다. 동적 조건, 지도 범위, 거리 정렬처럼 조합이 복잡한 검색에 QueryDSL을 사용한다.

반복 배치는 처리 완료 데이터가 조회 대상에서 빠지는 구조라면 다음처럼 첫 페이지를 다시 조회할 수 있다.

```java
PageRequest.of(0, batchSize)
```

offset을 증가시키면서 대상이 동시에 줄어드는 방식은 건너뛰기를 유발할 수 있으므로 사용하지 않는다.

Entity 연관관계를 우선 사용하고 같은 식별자를 불필요하게 중복 저장하지 않는다. 단, 외부 환경 간 데이터 이동에서는 내부 PK가 아닌 안정적인 외부 식별자 `contentId`로 매핑한다.

---

## 10. 트랜잭션과 데이터 안전성

가장 중요한 원칙은 성공한 단위를 보존하는 것이다.

```text
Batch/Place 1 성공 -> 즉시 커밋
Batch/Place 2 성공 -> 즉시 커밋
Batch/Place 3 실패 -> 3만 미반영
다음 실행 -> 미처리 또는 변경된 대상부터 재시도
```

다음을 손실하거나 일괄 삭제하지 않는다.

* 기존 `PlacePetInfo`
* 기존 `PlacePetPolicy`
* 사람이 검토하거나 수정한 정책
* 이전 실행에서 성공한 장소

외부 API 호출 전체를 하나의 장기 DB 트랜잭션으로 묶지 않는다. 예외를 `catch (Exception)`으로 잡아 조용히 무시하지 않고 대상 식별자, 단계와 원인을 로그에 남긴다.

---

## 11. 외부 API와 null 처리

외부 API는 다음 상황을 항상 고려한다.

* timeout
* 429 및 일일 호출 제한
* 5xx
* 빈 전체 snapshot
* 개별 상세 데이터 없음
* null 및 빈 문자열
* 중복 또는 누락된 외부 식별자
* 잘못된 숫자와 좌표

전체 snapshot의 빈 응답과 개별 상세의 `NO_DATA`는 의미가 다르다. 전체 snapshot이 비었다고 모든 기존 데이터를 비활성화하지 않는다.

---

## 12. 테스트 원칙

Java 전체 테스트:

```powershell
.\gradlew.bat test
```

Python 정책 스크립트 테스트:

```powershell
python -m unittest discover -s scripts/place-policy -p "test_*.py"
```

정책 규칙 변경 시 최소한 다음 경계를 검증한다.

* `NO_DATA`
* 전 구역 / 일부 구역 / 출입 불가 / 정보 부족
* 전 견종과 맹견
* 맹견 전용 입마개와 일반 입마개
* 장비 설명의 무게와 입장 체중 제한
* `미만`과 `이하`
* 여러 체중 또는 마릿수의 충돌
* 변경 원문에서 기존 수동 정책 보존
* 원문 누락 시 기존 정책 보존
* 검토 요청 중복 방지
* 장소 단위 실패 후 다음 실행 재처리

H2와 MySQL의 함수, collation, 잠금 동작이 다를 수 있으므로 DB 의존 쿼리를 변경할 때는 실제 MySQL에서도 검증한다.

---

## 13. 코드 작성 원칙

1. 기존 Entity, Repository, Service와 DB 관계를 먼저 확인한다.
2. 현재 운영 흐름과 레거시 코드를 구분한다.
3. 최소 변경으로 해결하고 관련 없는 구조를 함께 개편하지 않는다.
4. 외부 API DTO, Entity, 정책 분류 결과, API 응답 DTO를 분리한다.
5. 정책 원문에 없는 사실을 추측하지 않는다.
6. Python과 Java 규칙 구현의 동등성을 확인한다.
7. 배치와 장소 단위 데이터 정합성을 확인한다.
8. 로컬 PK를 원격 DB에서도 같다고 가정하지 않는다.
9. 자동 갱신이 사람의 검토 결과를 덮어쓰지 않는지 확인한다.
10. 정상 응답뿐 아니라 timeout, 429, 5xx, 빈 응답과 부분 실패를 테스트한다.
11. 변경 후 Java 테스트와 필요한 Python 테스트를 실행한다.

---

## 14. 핵심 데이터 흐름

```text
Tour API Sync snapshot
  -> Place
  -> 변경된 장소의 detailPetTour2
  -> PlacePetInfo
  -> 규칙 기반 분류(Python 초기 구축 / Java 운영 동기화)
  -> PlacePetPolicy
  -> Pet 정보와 비교
  -> GREEN / YELLOW / GREY / RED

모호하거나 상충하는 정책
  -> PlacePetPolicyReview(PENDING)
  -> 사람 검토
  -> 정책 적용 또는 기존 정책 유지
```

최종 목표는 정책 원문에 없는 내용을 추측하지 않으면서 사용자에게 다음을 안정적으로 제공하는 것이다.

* 입장 가능
* 조건부 가능
* 정보 부족
* 입장 불가
