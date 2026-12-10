# book-lecture-shop

![CI](https://github.com/jsy-codes/book-lecture-shop/actions/workflows/ci.yml/badge.svg?branch=main)

책을 팔고, 책 구매자에게 연결된 온라인 강의 시청 권한을 주는 자격증 준비(SQLD, 정보처리기사) 도메인의 쇼핑몰 서버 앱입니다.

> 개선 전 상태는 태그 `v0-baseline`에 고정돼 있고, 재설계는 `develop` 브랜치에서 했습니다(1~6단계 완료).
> 목표는 주문·재고·결제의 정합성, 동시성 제어, 쿼리 성능, 대량 쓰기를 직접 **재현하고 측정해서** 개선하는 것입니다.
> 결정과 수치는 아래 ADR에 있습니다.

## 기술 스택

Java 21, Spring Boot 3.5, Spring Data JPA(+ QueryDSL), Thymeleaf, Spring Security(세션 로그인), Gradle, MySQL 8(Flyway), Redis 7(진도 버퍼), Caffeine(접근 확인 캐시), Micrometer/Actuator(지표), Testcontainers

## 실행 방법

사전 준비: JDK 21, Docker

```bash
cp .env.example .env      # 값을 필요에 맞게 수정 (.env는 커밋되지 않음)
docker compose up -d      # MySQL 8.0과 Redis 7 실행
docker compose ps         # STATUS가 healthy가 될 때까지 대기
./gradlew bootRun         # http://localhost:8080
```

강의 재생과 진도 저장을 화면에서 확인하려면 데모 강의를 만들어 주는 옵션을 켭니다(기본은 꺼짐, 이미 있으면 건너뜀).
앱 로그에 `user1@bookify.com / password1`로 로그인한 뒤 열 재생 주소가 출력됩니다.

```powershell
$env:APP_SEED_DEMO_COURSE="true"; ./gradlew bootRun
```

IntelliJ에서는 `BookLectureShopApplication`을 실행하면 됩니다. 앱은 프로젝트 루트의 `.env`를 자동으로 읽으므로 IntelliJ 환경변수 설정은 필요 없습니다.

- 기본 프로파일은 `dev`이며, 시작 시 시드 데이터(`InitDB`)가 생성됩니다. 시드 계정은 `InitDB.java`를 참고하세요.
- 스키마는 Flyway(`src/main/resources/db/migration`)가 만들고, Hibernate는 `ddl-auto: validate`로 엔티티와 일치하는지만 검사합니다. 시드 데이터는 DB가 비어 있을 때 한 번만 들어갑니다.
- DB를 처음 상태로 되돌리려면 `docker compose down -v` 후 다시 `up -d` 하세요.
- `prod` 프로파일은 접속 정보 기본값이 없습니다. `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`가 필요합니다.
- 접속 정보는 `.env`(MYSQL_*) 또는 환경변수 `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`로 바꿀 수 있고, `JPA_SHOW_SQL`, `HIBERNATE_SQL_LOG_LEVEL`도 지원합니다.
- 컨테이너 중지는 `docker compose down`, 데이터까지 삭제하려면 `docker compose down -v`입니다.

## 테스트

```bash
./gradlew test
```

재고 동시성 재현/비교 테스트(`@Tag("concurrency")`)는 오래 걸리고 수치를 보는 용도라 기본 `test`에서 제외되어 있습니다. 따로 실행합니다.

```bash
./gradlew concurrencyTest
```

수치를 재는 테스트(`@Tag("performance")`)도 기본 `test`에서 제외되어 있습니다. 결과 표는 `build/performance-report-*.txt`에 저장됩니다.

```bash
./gradlew performanceTest                                    # 전체
./gradlew performanceTest --tests "*ProgressCachedLoadTest"  # 하나만
```

Docker Desktop이 켜져 있어야 합니다. 테스트가 Testcontainers로 MySQL 8.0 컨테이너를 직접 띄우므로 로컬 DB(`docker compose`)와는 무관하게 실행됩니다. GitHub Actions(`.github/workflows/ci.yml`)에서도 같은 테스트가 푸시마다 실행됩니다.

## 설계 결정 (ADR)

- [ADR-0001 상품 모델: 책 판매 + 수강권(Enrollment) 저장](docs/adr/0001-product-and-enrollment-model.md)
- [ADR-0002 재고 차감은 비관적 락으로 (4가지 방식 측정 비교, 커넥션 풀 고갈 발견)](docs/adr/0002-stock-concurrency.md)
- [ADR-0003 결제: 재고 선점 -> 결제(트랜잭션 밖) -> 확정, 멱등성 키, 동시성 측정](docs/adr/0003-payment-flow.md)
- [ADR-0004 조회 성능: N+1 1,102문 -> 2문, keyset 페이징, 인덱스를 못 쓰던 쿼리 발견](docs/adr/0004-query-performance.md)
- [ADR-0005 수강권 동시성: 동시 결제 실패, 취소 후 수강권 잔존, 결제 후 수강권 회수를 재현하고 수정](docs/adr/0005-enrollment-concurrency.md)
- [ADR-0006 수강 진도: DB 직접 쓰기 기준선(동시 시청자 약 3,500명)과 묶음 쓰기 100배, Redis write-behind와 접근 확인 캐시로 약 45배, flush 튜닝 (완료)](docs/adr/0006-lecture-progress.md)

## 측정 결과 한눈에

| 주제 | 전 | 후 | 자세히 |
|---|---|---|---|
| 주문 목록 조회 | 쿼리 1,102문 (N+1) | 2문 | ADR-0004 |
| 진도 저장 (10스레드, 초당) | DB 직접 342건 | write-behind 1,027건 -> + 접근 확인 캐시 15,400건 | ADR-0006 |
| 진도 flush | 실행당 한도 1만 건 | 5만 건(묶음 500 x 100) | ADR-0006 측정 5 |

로컬 Docker(MySQL, Redis 각 한 대), 같은 노트북에서 부하를 만든 값이라 절대 수치보다 전후 비교로 읽어 주세요. 운영 중 flush 상태는 `/actuator/metrics/progress.flush.*`(ADMIN)로 봅니다.

## 로드맵

| 단계 | 내용 | 상태 |
|---|---|---|
| 0 | 정리와 보안 수정 | 완료 |
| 1 | MySQL, Docker Compose, Flyway, Testcontainers, CI | 완료 |
| 2 | 도메인 재설계 (수강권, 장바구니, 다중 상품 주문, 주문 상태 전이, 금액·할인 저장) | 완료 |
| 3 | 재고 동시성 제어 (락 방식 비교, 수치화) | 완료 |
| 4 | 결제 (멱등성, 보상 트랜잭션, 주문 만료) | 완료 |
| 5 | 쿼리 성능 (N+1, 페이징, 인덱스) | 완료 |
| 6 | 수강권과 진도 (진도 저장 write-behind, 캐시, 측정, flush 지표) | 완료 |
| 7 | Outbox, Kafka, 실제 PostgreSQL | 하지 않음 (요구가 없어서 범위에서 제외) |

## 알려진 문제 (v0-baseline 기준)

고친 항목은 체크했습니다. 체크되지 않은 항목은 해당 단계에서 다룹니다.

- [x] 주문 취소 시 주문자 본인 검사가 없음 (IDOR)
- [x] 주문 폼에 전체 회원 목록이 노출됨
- [x] `POST /order`, `POST /orders` 중복 엔드포인트
- [x] CSRF 전체 비활성화, 역할 기반 URL 인가 규칙 없음
- [x] DB 파일 커밋, DB 비밀번호 하드코딩, `gradlew` 실행 권한 없음
- [x] 도서 상세 화면에 공지사항용 삭제 폼이 복사돼 있어 관리자 접속 시 500 에러 (폼 제거, 도서 삭제 기능은 단계 2에서 재구현)
- [x] 재고 차감에 락/`@Version`이 없어 동시 주문 시 초과 판매 가능 (비관적 락 적용, [ADR-0002](docs/adr/0002-stock-concurrency.md))
- [x] 동시 주문이 커넥션 풀 크기 이상이면 ID 시퀀스 테이블 때문에 풀이 고갈되어 30초 멈춤 (V9, ADR-0002)
- [x] 같은 주문 중복 취소가 500이 되고, 같은 상품의 서로 다른 주문을 동시에 취소하면 대부분 실패 (주문/상품 행 락으로 수정, ADR-0002 "주문 취소의 동시성")
- [x] 장바구니의 같은 상품 동시 추가가 유니크 제약 위반으로 실패 → `insert ... on duplicate key update` 한 문장으로 변경 (`CartRaceTest`)
- [x] 같은 강의를 여는 주문의 동시 결제는 유니크 위반으로 실패하고, 동시 취소는 수강권이 남고, 취소+결제는 수강권이 회수됨 → upsert, 행 잠금, READ COMMITTED ([ADR-0005](docs/adr/0005-enrollment-concurrency.md))
- [x] 할인 금액을 계산만 하고 적용하지 않으며, `Order.totalPrice`가 저장되지 않음 → 주문 금액·할인 저장 (V5)
- [x] 주문 목록에 N+1(1,102문)과 페이징 없음 → DTO 조회와 페이징, 도서 글 목록 인덱스/keyset, 주문 폼 응답 축소 ([ADR-0004](docs/adr/0004-query-performance.md))
- [x] 테스트가 `contextLoads` 하나뿐 (Testcontainers 기반 보안 회귀 테스트 추가, 도메인 테스트는 이후 단계에서 보강)
- [x] `ddl-auto: create` 사용 (Flyway + `validate`로 교체)
- [x] 상단 메뉴에 로그인 상태와 무관하게 로그인 버튼이 표시되고, 로그아웃 UI가 없음
- [x] `Review` 엔티티만 있고 Repository, Service, 화면이 없음 → 엔티티 삭제 (`reviews` 테이블은 유지)
- [x] 주문 URL이 `/order`와 `/orders`로 섞여 있음 → `GET /orders/new`, `POST /orders`로 정리
- [x] 존재하지 않는 상품을 주문하면 `RuntimeException`으로 500 에러 페이지가 표시됨 → 404/409/400으로 구분해 응답
- [x] QnA·공지 게시판이 `RuntimeException`/`IllegalArgumentException`으로 500, 삭제된 QnA가 상세에서 보임, 작성 시 클라이언트가 status를 지정, 컨트롤러(ADMIN만)와 서비스(ADMIN·AUTHOR·작성자)의 권한 규칙 불일치 → 404/409/400 응답, 권한 규칙을 서비스로 통일 (`QnaBoardIntegrationTest`, `NoticeBoardIntegrationTest`)
- [x] `BookPost.categoryType`이 숫자(ORDINAL)로 저장되던 문제 → STRING 전환 (V4 마이그레이션)
- [x] `AccessDeniedException`이 상태 코드 200 + 알림 페이지로 응답됨 → 403으로 변경하고 테스트 수정
- [x] 도서 글쓰기로 만든 책의 `author`가 항상 null → 등록한 사용자로 저장 (`BookPostCreateIntegrationTest`). 잘못된 `java.nio` 예외 클래스도 Spring 예외로 교체

## 남은 한계

- 환불 반영 지연 최대 약 1분 30초, 스케줄러(주문 만료, 결제 대사)에 분산 락이 없음
- 진도 접근 확인 캐시는 프로세스 안에 있어 앱이 여러 대면 회수 반영이 각각 최대 30초 늦음
- 일부 테스트가 `Thread.sleep` 타이밍에 의존함, 다른 엔티티의 ID는 아직 시퀀스 테이블 방식
- 할인은 고정 10%만 지원
- 부하 측정은 서비스 계층 직접 호출이고, HTTP와 보안 필터를 거친 전체 경로는 재지 않음