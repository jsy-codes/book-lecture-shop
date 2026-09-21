# book-lecture-shop

책을 팔고, 책 구매자에게 연결된 온라인 강의 시청 권한을 주는 자격증 준비(SQLD, 정보처리기사) 도메인의 쇼핑몰 서버 앱입니다.

> 현재 **재설계 진행 중**입니다. 개선 전 상태는 태그 `v0-baseline`에 고정돼 있고, 재설계는 `develop-v1` 브랜치에서 진행합니다.
> 목표는 주문·재고·결제의 정합성, 동시성 제어, 쿼리 성능을 직접 측정하고 개선하는 것입니다.

## 기술 스택

Java 21, Spring Boot 3.5, Spring Data JPA, Thymeleaf, Spring Security(세션 로그인), Gradle, H2(로컬 임시 사용)

## 실행 방법 (현재)

IntelliJ에서 `BookLectureShopApplication`을 실행하거나, 터미널에서 아래를 실행합니다.

```bash
./gradlew bootRun
# http://localhost:8080
```

- 기본 프로파일은 `dev`이며, 시작 시 시드 데이터(`InitDB`)가 생성됩니다. 시드 계정은 `InitDB.java`를 참고하세요.
- DB는 기본값으로 `~/book_lecture_db` H2 파일 DB를 사용합니다. 이전 버전의 파일은 비밀번호 `1234`로 만들어졌으므로 한 번 삭제해야 합니다.
  `rm ~/book_lecture_db.mv.db`
- 설정은 환경변수로 바꿀 수 있습니다: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_DRIVER`, `JPA_DDL_AUTO`, `JPA_SHOW_SQL`, `JPA_DIALECT`, `HIBERNATE_SQL_LOG_LEVEL`

### MySQL 실행 (Docker Compose)

Docker가 설치돼 있어야 합니다. 앱이 MySQL에 연결되도록 바꾸는 작업은 다음 커밋에서 진행하며, 지금은 DB 컨테이너만 띄울 수 있습니다.

```bash
cp .env.example .env      # 값을 필요에 맞게 수정 (.env는 커밋되지 않음)
docker compose up -d      # MySQL 8.0 실행
docker compose ps         # STATUS가 healthy가 될 때까지 대기
docker compose down       # 중지 (데이터 유지) / 데이터까지 삭제하려면 down -v
```

## 로드맵

| 단계 | 내용 | 상태 |
|---|---|---|
| 0 | 정리와 보안 수정 | 완료 |
| 1 | MySQL, Docker Compose, Flyway, Testcontainers, CI | 예정 |
| 2 | 도메인 재설계 (장바구니, 다중 상품 주문, 주문 상태 머신, 할인) | 예정 |
| 3 | 재고 동시성 제어 (락 방식 비교, 수치화) | 예정 |
| 4 | 결제 (멱등성, 보상 트랜잭션, 주문 만료) | 예정 |
| 5 | 쿼리 성능 (N+1, 페이징, 인덱스) | 예정 |
| 6 | 수강권과 진도 | 예정 |

## 알려진 문제 (v0-baseline 기준)

고친 항목은 체크했습니다. 체크되지 않은 항목은 해당 단계에서 다룹니다.

- [x] 주문 취소 시 주문자 본인 검사가 없음 (IDOR)
- [x] 주문 폼에 전체 회원 목록이 노출됨
- [x] `POST /order`, `POST /orders` 중복 엔드포인트
- [x] CSRF 전체 비활성화, 역할 기반 URL 인가 규칙 없음
- [x] DB 파일 커밋, DB 비밀번호 하드코딩, `gradlew` 실행 권한 없음
- [x] 도서 상세 화면에 공지사항용 삭제 폼이 복사돼 있어 관리자 접속 시 500 에러 (폼 제거, 도서 삭제 기능은 단계 2에서 재구현)
- [ ] 재고 차감에 락/`@Version`이 없어 동시 주문 시 초과 판매 가능 (단계 3에서 재현 테스트 후 해결)
- [ ] 할인 금액을 계산만 하고 적용하지 않으며, `Order.totalPrice`가 저장되지 않음 (단계 2)
- [ ] `OrderRepository.findAllByString`에 fetch join과 페이징이 없음 (단계 5)
- [ ] 테스트가 `contextLoads` 하나뿐 (단계 1에서 Testcontainers 기반으로 보강)
- [ ] `ddl-auto: create` 사용 (단계 1에서 Flyway로 교체)
- [ ] 상단 메뉴에 로그인 상태와 무관하게 로그인 버튼이 표시되고, 로그아웃 UI가 없음
- [ ] `Review` 엔티티만 있고 Repository, Service, 화면이 없음 (미사용 코드)
- [ ] 주문 URL이 `/order`와 `/orders`로 섞여 있음 (단계 2에서 정리)

> 초과 판매는 코드상 가능하다는 판단이며, 아직 실제로 재현해보지 않았습니다.