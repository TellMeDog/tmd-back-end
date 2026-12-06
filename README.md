# TellMeDog · Backend

반려견의 체중·견종·보유 장비와 장소의 출입 정책을 비교해, 방문 전 확인할 조건을 안내하는 장소 검색 서비스입니다.

장소마다 다르게 작성된 반려동물 동반 안내를 정형화하고, 공공데이터 수집부터 정책 판정·사용자 후기까지 연결하는 Spring Boot 모놀리스 백엔드를 구현했습니다.

> 이 문서는 현재 저장소의 구현을 설명합니다. 운영 배포 상태, 실사용자 수, 부하 테스트 성능 수치는 별도로 검증하지 않았습니다.

## 개발 기간과 담당 역할

* 개발 기간: 2026년 7월 21일 ~ 2026년 9월 20일
* 팀 구성: 4명 — 프런트엔드 2명, 백엔드 2명
* 본인 역할: 팀장, 백엔드 개발, 인프라 담당
* 본인 담당 기능: 유저 인증, 지도, 즐겨찾기, 데이터 분석

아래 설계와 기능 설명은 팀 프로젝트 전체의 현재 구현을 다룹니다. 개인 담당 범위는 위 항목을 기준으로 합니다.

## 해결하려는 문제

“반려동물 동반 가능”이라는 정보만으로는 실제 방문 가능 여부를 판단하기 어렵습니다. 같은 동반 가능 장소라도 체중 제한, 일부 구역만 허용, 이동장 필수, 맹견 입마개 조건 등이 다르기 때문입니다.

TellMeDog는 원문을 `PlacePetInfo`에 보존하고 비교 가능한 조건을 `PlacePetPolicy`로 분리합니다. 이후 사용자가 선택한 반려견 정보와 정책을 비교해 지도 마커로 결과를 제공합니다. 원문에 없는 조건은 임의로 채우지 않으며, 모호하거나 상충하는 정책은 검토 대상으로 기록합니다.

## 주요 기능

| 영역 | 구현 내용 |
| --- | --- |
| 장소 검색 | 지도 범위·카테고리·키워드 검색, 거리순 목록, 페이지네이션 |
| 맞춤 정책 판정 | 체중·견종·목줄·입마개·이동장 조건 비교, 4가지 마커 색상 |
| 반려견 관리 | 반려견 등록·수정·삭제, 보유 장비와 체중·견종 관리 |
| 리뷰 | 평점·방문 피드백·정책 불일치 사유·이미지 등록, 장소별 및 내 리뷰 조회 |
| 즐겨찾기 | 장소 저장·해제, 선택한 반려견 기준 판정을 포함한 목록 조회 |
| 인증 | 이메일 인증 회원가입, BCrypt 비밀번호 저장, JWT 로그인·재발급, 토큰 용도 검증 |
| 이미지 | R2 Presigned PUT 직접 업로드, 완료 검증, 사용처 연결, 미사용 객체 정리 |
| 데이터 동기화 | Tour API 장소·정책·카테고리 및 동물병원 공공데이터 동기화 |

## 기술 구성

| 구분 | 기술 및 용도 |
| --- | --- |
| 언어·프레임워크 | Java 21, Spring Boot 4.1.0 |
| 데이터 접근 | Spring Data JPA, Hibernate, QueryDSL 5.1 |
| 저장소 | MySQL, Redis |
| 인증 | Spring Security, JWT |
| 수집·스케줄 | RestClient, Spring Scheduling, Redis 기반 ShedLock |
| 정책 전처리 | Python 표준 라이브러리, PowerShell |
| 이미지 저장 | Cloudflare R2, AWS SDK for Java의 S3 호환 API |
| 테스트 | JUnit 5, Mockito, Spring Boot Test, H2, Python unittest |
| 개발·배포 구성 | Gradle Wrapper, Docker Compose, GitHub Actions, Railway Railpack |
| API 문서 | springdoc-openapi / Swagger UI |

Redis는 이메일 인증 상태, Refresh Token, 카테고리 캐시와 스케줄 분산 잠금에 사용합니다.

정책 생성은 LLM 호출 없이 수행합니다. 초기 대량 생성은 Python 스크립트, 운영 동기화는 Java 규칙 분류기가 담당합니다. 두 구현은 같은 [공통 정책 사례 25개](src/test/resources/policy/golden-cases.json)로 전체 정책 필드와 검토·조건부 사유를 검증합니다. Spring AI 의존성, NVIDIA 설정 및 이전 분석 API는 제거했습니다.

## 시스템 구성

```mermaid
flowchart LR
    Client[클라이언트] --> API[Spring Boot API]
    API --> DB[(MySQL)]
    API --> Redis[(Redis)]
    API --> R2[Cloudflare R2]
    Client -->|Presigned PUT · 이미지 본문| R2
    Scheduler[스케줄러 / 단발 실행 Runner] --> Sync[동기화 서비스]
    Sync --> Tour[Tour API]
    Sync --> Hospital[동물병원 공공 API]
    Sync -->|장소별 상세 처리와 규칙 분류| DB
    Sync -->|ShedLock| Redis
    Local[로컬 Python 정책 생성] --> CSV[정책 / 검토 CSV]
```

사용자 API와 동기화 작업은 같은 Spring Boot 코드베이스에 있습니다. 동기화는 설정으로 활성화하며, 단발 실행 Runner를 사용하면 작업 후 애플리케이션을 종료할 수도 있습니다. 별도 Worker 서비스나 메시지 큐를 운영하는 구조는 아닙니다.

### 핵심 도메인 관계

```mermaid
erDiagram
    USER ||--o{ PET : owns
    USER ||--o{ REVIEW : writes
    USER ||--o{ FAVORITE : saves
    USER ||--o{ IMAGE_UPLOAD : uploads
    PLACE ||--o{ REVIEW : receives
    PLACE ||--o{ FAVORITE : bookmarked
    PET o|--o{ REVIEW : accompanies
    PLACE ||--o| PLACE_PET_INFO : raw_policy
    PLACE ||--o| PLACE_PET_POLICY : structured_policy
    PLACE ||--o{ PLACE_PET_POLICY_REVIEW : needs_review
```

`Place.id`는 내부 PK, `contentId`는 외부 원천 식별자입니다. Tour API와 동물병원 데이터는 `PlaceSource`로 구분합니다. 로컬 DB와 Railway DB 사이에서 데이터를 옮길 때는 내부 PK가 같다고 가정하지 않고 `contentId`로 장소를 매핑합니다.

## 주요 설계와 문제 해결

### 1. 원문과 판정용 정책을 분리

원문은 수집 당시의 근거이고, 정형 정책은 반려견과 비교하기 위한 데이터입니다. 두 데이터를 분리해 규칙을 수정하거나 검토할 때 원문을 다시 확인할 수 있게 했습니다.

```text
detailPetTour2 → PlacePetInfo → 규칙 기반 분류 → PlacePetPolicy → 반려견과 비교
                                      └→ 모호한 결과는 검토 요청 생성
```

정책 Boolean은 `true / false / null`을 구분합니다. 예를 들어 조건이 언급되지 않은 상태를 곧바로 “필수 아님”으로 저장하지 않습니다. 체중도 `LESS_THAN`과 `LESS_THAN_OR_EQUAL`을 분리해 10kg 미만과 10kg 이하의 경계를 보존합니다.

정책 데이터가 없는 응답은 `PetInfoStatus.NO_DATA`로 저장합니다. 이로써 “아직 조회하지 않음”과 “조회했지만 정책 없음”을 구분합니다.

관련 코드: [Java 정책 분류기](src/main/java/com/tmd/backend/service/place/PlacePetPolicyClassifier.java), [Python 정책 생성](scripts/place-policy/generate_policy.py), [마커 판정](src/main/java/com/tmd/backend/service/place/MarkerColorService.java)

### 2. 반려견별 판정과 정보 부족의 구분

| 결과 | 현재 판정 기준 |
| --- | --- |
| `GREY` | 반려견 미선택, 정책 없음 또는 동반 가능 구역이 `UNKNOWN` |
| `RED` | 출입 불가 또는 알려진 체중·견종·필수 장비 조건 위반 |
| `YELLOW` | 알려진 위반이 없고 일부 구역·사전 문의·검토 대기 등 추가 확인이 필요 |
| `GREEN` | 위 분기에 해당하지 않는 경우 |

판정은 `GREY → RED → YELLOW → GREEN` 순으로 적용합니다. 현재 동물병원은 반려견을 선택했을 때 `GREEN`으로 처리합니다. `GREEN`은 저장된 규칙에 따른 안내이며, 실제 입장을 보장하거나 모든 조건이 확인되었다는 의미는 아닙니다.

맹견 전용 입마개 조건과 일반 입마개 필수 조건, 장비 설명에 등장하는 무게와 입장 체중 제한을 구분하도록 분류 규칙과 경계 테스트를 두었습니다.

### 3. 실패한 장소부터 재처리하는 동기화

Tour API 전체 snapshot을 받아 장소를 생성·수정하고, 사라진 장소는 삭제 대신 `active=false`로 전환합니다. 상세 정책은 신규·미처리·원천 버전 변경 장소를 대상으로 수집합니다.

* 전체 snapshot의 페이지 수집 결과를 `totalCount`와 대조하고, 빈 전체 응답 및 중복·누락 식별자를 방어합니다.
* `modifiedTime`과 `petInfoSyncedModifiedTime`을 비교해 재수집 대상을 정합니다.
* 상세 처리는 장소별 `REQUIRES_NEW` 트랜잭션으로 분리합니다.
* 한 장소가 실패해도 앞서 성공한 장소는 커밋된 상태를 유지합니다.
* 429는 상세 수집 중단으로 처리하고, 다른 개별 오류는 로그를 남긴 뒤 다음 장소를 진행합니다.
* 상세 동기화가 성공한 뒤 처리 버전을 기록하므로 실패 대상은 다음 실행에 다시 포함됩니다.
* ShedLock으로 여러 인스턴스의 동일 동기화 작업 중복 실행을 제한합니다.

`tourapi.sync.detail-limit`은 **실행당 상세 처리 수**입니다. 날짜별 누적 API 호출량을 보장하는 카운터는 아직 없습니다.

관련 코드: [전체 동기화](src/main/java/com/tmd/backend/service/place/sync/TourApiSyncService.java), [상세 처리](src/main/java/com/tmd/backend/service/place/sync/PlaceDetailSyncProcessor.java), [snapshot 반영](src/main/java/com/tmd/backend/service/place/sync/PlaceSnapshotProcessor.java)

### 4. 자동 분류와 사람의 검토 연결

운영 동기화 중 모순이나 모호한 조건을 발견하면 `PlacePetPolicyReview`에 제안 정책과 검토 사유를 기록합니다. 기존 정책이 있으면 해당 분기에서 값을 유지하고 `reviewPending`을 설정합니다. 동일한 `place_id + source_modified_time` 검토 요청은 중복 생성하지 않습니다.

`policyOrigin=AUTO`이면서 검토 대기 중이 아닌 정책만 자동 갱신합니다. 사람이 검토한 `MANUAL` 정책, 출처가 없는 기존 정책(`NULL`), 검토 대기 정책은 분류 결과가 명확하더라도 보존하고 새 제안을 검토 요청으로 남깁니다. 검토 SQL의 `APPLY`와 `KEEP`는 모두 `MANUAL`로 기록합니다. 검토 당시의 원천 버전이 현재 장소 버전과 일치할 때만 정책 변경과 검토 완료를 하나의 SQL 문으로 반영합니다. 낙관적 잠금용 `version`도 증가시켜, 검토 이전에 읽은 자동 동기화가 뒤늦게 저장되는 경우 롤백하도록 했습니다.

오프라인 Python 실행에서는 기존 CSV와 원문 fingerprint를 비교합니다. 원문 변경·누락 시 기존 정책을 보존하고 제안값을 별도로 남깁니다. 전체 재생성 옵션은 기존 결과를 대체하므로 기본 증분 실행과 구분합니다.

현재 검토 대기 데이터의 추출 및 적용은 [검토 export 스크립트](scripts/place-policy/export_railway_policy_reviews.ps1)와 [검토 결과 SQL 생성기](scripts/place-policy/build_policy_review_resolution_import.py)를 사용합니다. 관리자 검수 API는 아직 구현하지 않았습니다.

### 5. R2 직접 업로드와 삭제 작업 보존

이미지 본문은 API 서버를 경유하지 않고 R2로 직접 전송합니다.

```text
업로드 URL 발급 → 클라이언트 PUT → 업로드 완료 검증 → 반려견/리뷰에 연결
```

완료 API는 R2 객체의 크기·Content-Type을 기대값과 비교하고, 임시 객체를 최종 키로 복사합니다. 소유자·용도·상태를 검증한 `READY` 업로드만 도메인에 연결합니다. 완료된 업로드의 완료 API 재호출은 기존 결과를 반환합니다.

미사용 업로드는 만료 후 정리합니다. 이미지 교체·삭제·탈퇴 시에는 삭제 작업을 DB에 남겨 외부 저장소 삭제가 실패하더라도 다음 정리 작업에서 재시도할 수 있게 했습니다.

관련 코드 및 계약: [ImageService](src/main/java/com/tmd/backend/service/image/ImageService.java), [이미지 업로드 문서](docs/image-upload.md)

### 6. 지도 마커와 상세 목록 조회 분리

지도에는 전체 마커를, 바텀시트에는 페이지 단위 목록을 제공합니다. 목록은 QueryDSL로 지도 범위·카테고리·키워드 조건을 조합하고, 현재 좌표와의 거리 및 장소 ID 순으로 정렬합니다.

정책은 fetch join으로 함께 조회하고, 리뷰 조회 패턴에 맞춘 복합 인덱스를 선언했습니다. 카테고리는 Redis에 캐시하며 동기화 후 무효화합니다. 인덱스와 캐시의 성능 개선 폭은 아직 측정하지 않았습니다.

관련 코드 및 계약: [장소 쿼리](src/main/java/com/tmd/backend/repository/place/PlaceRepositoryImpl.java), [장소 검색 API 문서](docs/place-search-api-changes.md)

## API 안내

기본 포트 `8080` 기준:

* Swagger UI: `http://localhost:8080/swagger-ui/index.html`
* OpenAPI JSON: `http://localhost:8080/v3/api-docs`
* 인증 헤더: `Authorization: Bearer {accessToken}`
* Refresh Token: HttpOnly 쿠키로 전달하고 Redis 저장값과 대조해 재발급

JWT에는 `token_type` claim으로 용도를 기록합니다. 일반 API의 Bearer 인증은 `ACCESS`, 재발급은 `REFRESH`만 허용하며, 서명·만료·subject도 검증합니다. Refresh Token은 Redis 저장값과 일치해야 하고 재발급 시 교체됩니다. 토큰마다 고유한 `jti`를 넣어 같은 시각에 발급해도 서로 다른 값이 되도록 했습니다.

용도 값이 없는 기존 토큰은 허용하지 않습니다. 이 변경을 배포하면 기존 사용자는 다시 로그인해야 합니다. 소셜 로그인은 지원하지 않습니다. 기존 회원 DB의 provider 값은 스키마 호환 목적으로만 유지합니다.

| 영역 | 대표 API |
| --- | --- |
| 인증 | `POST /auth/signup`, `/auth/login`, `/auth/reissue` |
| 이메일 인증 | `POST /auth/send-verification-code`, `/auth/verify-email` |
| 내 정보 | `GET /users/me`, `DELETE /users/me` |
| 반려견 | `GET /pets`, `POST /pets`, `PUT /pets/{petId}`, `DELETE /pets/{petId}` |
| 장소 | `GET /places/search/category`, `/places/search/keyword`, `/places/{placeId}` |
| 장소 목록 | `GET /places/search/category/list`, `/places/search/keyword/list` |
| 카테고리 | `GET /places/search-categories`, `/places/categories` |
| 리뷰 | `POST /reviews/{placeId}`, `GET /reviews/{placeId}`, `PUT /reviews/{reviewId}`, `DELETE /reviews/{reviewId}` |
| 즐겨찾기 | `GET /favorites`, `POST /favorites/{placeId}`, `DELETE /favorites/{placeId}` |
| 이미지 | `POST /images/presigned-url`, `POST /images/uploads/{uploadId}/complete` |

장소 검색은 비회원도 사용할 수 있습니다. 선택한 `petId`를 전달할 때는 로그인 사용자 소유인지 검사합니다. 전체 요청·응답과 파라미터는 Swagger 및 상세 문서를 기준으로 합니다.

## 로컬 실행

### 준비

* JDK 21
* Docker 및 Docker Compose
* Python 3: 오프라인 정책 생성과 스크립트 테스트 시 필요
* Tour API, SMTP, Cloudflare R2 설정: 사용하는 외부 기능에 필요

[.env.example](.env.example)을 복사해 `.env`를 작성합니다. 실제 키나 운영 DB 값을 커밋하지 않습니다.

```powershell
Copy-Item .env.example .env
```

주요 설정은 다음과 같습니다. 전체 목록과 기본값은 `.env.example`을 참고하세요.

| 환경변수 | 용도 / 로컬 설정 |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | 저장소에 포함된 구성은 `dev` 사용 |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | `localhost`, `3306`, `tmd` |
| `DB_USERNAME`, `DB_PASSWORD` | 기본 Compose는 root 계정과 `DB_PASSWORD` 사용 |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, 빈 값. 기본 Compose Redis는 비밀번호 없음 |
| `JWT_SECRET` | 충분한 길이의 무작위 키를 Base64로 인코딩한 값 |
| `JWT_ACCESS_EXPIRATION`, `JWT_REFRESH_EXPIRATION` | 토큰 유효기간, 밀리초 |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | SMTP 발송 계정 |
| `TOUR_API_SERVICE_KEY` | 공공 API 인증키. 현재 동물병원 API 설정도 이 변수를 참조 |
| `R2_ENDPOINT`, `R2_ACCESS_KEY`, `R2_SECRET_KEY`, `R2_BUCKET`, `R2_PUBLIC_URL` | 이미지 저장소 |

Docker Compose는 `.env`를 읽지만 Spring Boot는 현재 `.env`를 자동으로 읽도록 구성되어 있지 않습니다. **앱 실행 전에 IDE의 환경변수 로딩 기능이나 셸 환경변수로 위 값을 주입해야 합니다.** `application-local.yaml`은 Git 추적 대상에서 제외되어 있으므로 실행 가이드는 `dev` 프로필을 기준으로 합니다.

### DB·Redis 및 앱 실행

`.env` 작성과 앱 환경변수 주입을 마친 뒤 실행합니다.

```powershell
docker compose up -d mysql redis
.\gradlew.bat bootRun --args="--spring.profiles.active=dev"
```

macOS/Linux에서는 `./gradlew`를 사용합니다. 현재 `dev` 설정은 `ddl-auto: update`이므로 최초 실행은 개발용 빈 DB를 사용하세요. R2 직접 업로드는 버킷 CORS와 공개 URL 설정도 필요하며, 로컬 로그인 흐름에서는 `Secure; SameSite=None` 쿠키 및 허용 origin에 맞는 HTTPS 구성을 확인해야 합니다.

동기화는 기본 비활성화입니다. 빈 DB에서 앱을 실행하는 것만으로 장소가 수집되지는 않습니다. 초기 장소 동기화는 유효한 API 키와 Redis를 준비한 뒤 별도 프로세스로 실행할 수 있습니다.

```powershell
.\gradlew.bat bootRun --args="--spring.profiles.active=dev --tourapi.sync.run-once=true"
```

단발 실행은 처리 후 앱을 종료합니다. 실행당 상세 처리 한도에 도달하면 미처리 장소는 다음 실행에서 이어서 처리됩니다. API 할당량을 확인한 후 재실행하세요. 이전 `/admin/seed/analyze` API는 제거했습니다.

### 오프라인 정책 CSV 생성

이미 `PlacePetInfo`를 수집한 로컬 Docker DB를 대상으로 실행합니다.

```powershell
.\scripts\place-policy\run.ps1
```

`.policy-work/place_pet_info.jsonl`을 추출하고 `exports/place_pet_policy.csv`, `exports/place_pet_policy_review.csv`를 생성합니다. 기본 증분 실행은 기존 CSV를 활용해 수동 수정값을 보존합니다. `-Full`은 기존 정책을 무시하고 재생성하므로 백업 후 사용합니다. 이 명령은 CSV를 생성하며 DB에 정책을 자동 반영하지 않습니다.

### 정책 출처 컬럼 반영

수동 정책 보호에는 `place_pet_policy.policy_origin VARCHAR(32) NULL`과 `version BIGINT NOT NULL DEFAULT 0` 컬럼이 필요합니다. Flyway는 사용하지 않습니다. 기본 `ddl-auto: update`에서는 앱 기동 시 컬럼을 추가하며, 수동 DDL 환경에서는 [동기화 스키마 SQL](scripts/place-policy/railway_sync_schema.sql)의 두 컬럼 추가 블록을 DB 백업 후 먼저 적용합니다. 운영 DB 변경은 배포 담당자가 수행해야 합니다.

기존 행의 출처는 `NULL`을 유지해 보수적으로 보호합니다. 출처를 확인하지 않은 상태에서 전체 행을 `AUTO`로 바꾸지 마세요. 기존 CSV를 반영한 정책도 출처가 없으면 보호되며, 직접 DB에서 정책을 수동 수정할 때는 `policy_origin='MANUAL'`과 `version=version+1`을 함께 기록해야 합니다.

검토 CSV의 `source_modified_time`은 export된 값을 유지합니다. 오래된 버전이나 이미 완료된 검토는 SQL 반영 대상에서 제외되므로 실행 후 `PENDING` 건수와 적용 결과를 확인합니다. 구버전의 수동 검토 CSV·SQL을 재사용하지 말고 새로 생성합니다.

### 스케줄 설정

| 작업 | 활성화 환경변수 | 기본 시각 · Asia/Seoul |
| --- | --- | --- |
| Tour API 장소·정책 | `TOUR_API_SYNC_ENABLED=true` | 매일 05:00 |
| Tour API 카테고리 | `TOUR_API_CATEGORY_SYNC_ENABLED=true` | 일요일 04:30 |
| 동물병원 | `ANIMAL_HOSPITAL_SYNC_ENABLED=true` | 매일 05:30 |

각 `*_RUN_ONCE` 설정은 작업 후 프로세스를 종료하므로 지속 실행하는 웹 서버에서는 `false`로 유지합니다. `SEED_MANUAL_ENABLED`도 기본값 `false`를 유지합니다.

## 테스트

```powershell
.\gradlew.bat test
python -m unittest discover -s scripts/place-policy -p "test_*.py"
```

Java 테스트 결과는 `build/reports/tests/test/index.html`에서 확인할 수 있습니다. 테스트에는 외부 LLM 키나 호출이 필요하지 않습니다.

| 검증 영역 | 주요 사례 |
| --- | --- |
| 정책 판정 | 체중 경계, 필수 장비, 맹견 조건, 정보 부족, 검토 대기 |
| 인증 | Access/Refresh 용도 혼용 차단, 만료·서명 검증, 보호 API의 401, Refresh Token 저장값 대조·교체 |
| 동기화 | 신규·변경·누락 장소, 상세 실패와 429, 검토 요청, 스케줄·단발 실행 |
| 검색·리뷰 | 지도 범위, 카테고리, 페이지 처리, 리뷰 통계 및 소유권 |
| 이미지 | 크기·타입·소유자·용도·상태 검증, 중복 사용, 삭제 재시도 |
| Python 생성 | 정책 분류, 원문 변경 시 기존 정책 보존, 누락 원문 보존 |
| 규칙 일관성·보호 | Java/Python 공통 25개 사례, 수동·기존·검토 대기 정책 보호, 정책 출처 저장·재조회 |
| 검토 SQL | APPLY/KEEP, 원천 버전 조건, 잘못된 정책·숫자·SQL 주입 입력 거부 |

현재 Repository 테스트는 H2를 사용합니다. MySQL 전용 함수·잠금·collation과 실제 R2 연동 검증은 별도 확인이 필요합니다. GitHub Actions는 `develop` 대상 PR과 push에서 Python 테스트와 `./gradlew clean build`를 실행합니다. Java 테스트가 실패하면 빌드가 실패하며, 테스트 리포트는 artifact로 보관합니다.

## 프로젝트 구조

```text
src/main/java/com/tmd/backend/
├─ controller/       HTTP API
├─ service/          도메인별 유스케이스, 정책 분류, 동기화
├─ domain/           Entity 및 도메인 타입
├─ repository/       JPA 및 QueryDSL 조회
├─ external/         Tour API·동물병원 API 클라이언트
├─ auth/             JWT 인증과 토큰 용도 검증
├─ config/           Security·Redis·R2·ShedLock 설정
├─ dto/              요청·응답 계약
└─ common/           오류 응답·공통 코드
scripts/place-policy/  오프라인 생성·검토·데이터 이전 도구
docs/                  API 계약 및 외부 API 참고 자료
```

## 현재 한계와 개선 방향

* **정책 규칙 일관성:** 공통 사례 확충 또는 규칙 구현 단일화
* **데이터 보호:** 규칙 버전·검수자·감사 이력 관리, 오래된 검토 요청 정리
* **운영 안전성:** snapshot 급감 감지, 날짜별 호출량 관리, 동기화 실행 이력과 알림
* **배포 재현성:** 운영 스키마 변경 절차·백업·복구 문서화, MySQL·Redis 통합 테스트. Flyway는 도입하지 않음
* **인증 보완:** 관리자 권한, 인증 시도 제한
* **관측·성능:** 메트릭과 요청 추적, 실제 데이터 기반 쿼리 분석·부하 테스트

## 관련 문서

* [장소 검색 API 계약](docs/place-search-api-changes.md)
* [이미지 업로드 흐름](docs/image-upload.md)
* [Tour API 참고 자료](docs/open-api/tour-pet-api/README.md)
* [Tour API 데이터 흐름](docs/open-api/tour-pet-api/api-flow.md)
