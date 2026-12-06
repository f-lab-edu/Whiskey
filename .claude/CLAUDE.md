# CLAUDE.md

이 저장소에서 작업할 때 지킬 규칙과 알아 둘 맥락입니다.

## 1) 프로젝트 개요

- **Whiskey**(Whisky + Key)는 위스키 리뷰와 구매를 다루는 백엔드 API 서버입니다. 프런트엔드는 없습니다. 결제 테스트용 정적 페이지(`module-api/src/main/resources/static/`)만 있습니다.
- 원격 저장소는 `f-lab-edu/Whiskey`이고 기본 브랜치는 `main`입니다. `main`에 푸시할 때마다 CD가 돌아 EC2에 배포합니다.
- 스택: Java 21 · Spring Boot 3.5.0 · Spring Data JPA + QueryDSL 5.1.0 · MySQL 8.0 + Flyway · Redis 7 · Spring Security + JWT(JJWT 0.11.5) · Spring Batch · Spring Retry · Toss Payments · springdoc(Swagger)
- Gradle 멀티모듈입니다. Java 21 toolchain, Boot BOM, 테스트 프로필 같은 공통 설정은 루트 `build.gradle`의 `subprojects`에 있습니다.

## 2) 모듈 구조와 의존 방향

| 모듈 | 담는 것 |
|---|---|
| `module-api` | 진입점(`WhiskeyApplication`), Controller · 요청/응답 DTO, Security 설정 · JWT 필터, Batch 잡, 활동 로그 AOP, Flyway 마이그레이션, `application*.yml` |
| `module-domain` | Entity, Service, Repository(QueryDSL 포함), 도메인 이벤트 · 리스너, 스케줄러, 결제 파사드 |
| `module-payment` | `PaymentClient` 인터페이스와 구현체(`TossPaymentClient`, `MockPaymentClient`), PG 통신 DTO |
| `module-common` | `ApiResponse`, `BaseErrorCode` · 도메인별 ErrorCode · `BusinessException` · `GlobalExceptionHandler`, JWT 토큰 처리, `@CurrentMemberId` |

```
module-api     → module-domain, module-common, module-payment
module-domain  → module-common, module-payment
module-payment → module-common
module-common  → (없음)
```

- 의존은 이 방향으로만 둡니다. 역방향 참조(예: `module-domain`이 `module-api`를 참조)를 만들지 않습니다.
- 모듈이 달라도 패키지와 클래스명이 같은 클래스(같은 FQCN)를 만들지 않습니다. 부트 jar에서 한쪽이 가려집니다. 지금도 `com.whiskey.payment.dto.PaymentConfirmRequest`가 `module-api`와 `module-payment`에 중복돼 있습니다.

## 3) 패키지 구조

모든 코드는 `com.whiskey` 아래에 둡니다.

- `module-api`: `com.whiskey.<도메인>.controller`, `com.whiskey.<도메인>.dto`. 공통 설정은 `com.whiskey.config`에 둡니다.
- `module-domain`: Entity는 `com.whiskey.domain.<도메인>` 바로 아래에, 나머지는 그 밑의 `dto` · `enums` · `repository` · `service` · `event`(`listener`) · `scheduler` · `facade` · `exception`에 둡니다.
- 도메인: `auth`, `member`, `whiskey`(`Cask` 포함), `review`, `order`, `stock`, `payment`, `log`(활동 로그)

## 4) 실행 · 빌드 · 테스트 명령

PowerShell에서는 `./gradlew` 대신 `.\gradlew`를 씁니다.

```bash
# 로컬 인프라: MySQL 3306(whiskey), Redis 6379
docker compose -f docker/docker-compose.yml up -d

# 환경변수 파일 (처음 한 번)
cp .env.example .env

# 앱 실행 (기본 프로필 local, 작업 디렉터리를 루트로 잡아 .env를 읽음)
./gradlew :module-api:bootRun

# 테스트용 인프라: MySQL 3307(whiskey_test), Redis 6380
docker compose -f docker/docker-compose.test.yml up -d

# 전체 테스트 (Gradle이 spring.profiles.active=test를 넣어 줌)
./gradlew test

# 모듈 · 클래스 단위
./gradlew :module-domain:test
./gradlew :module-api:test --tests "com.whiskey.integration.order.OrderCreateConcurrencyTest"

# 배포용 jar (Dockerfile은 module-api/build/libs/*.jar를 복사만 함)
./gradlew clean build -x test

# 부하 테스트 (loadtest 프로필로 띄운 서버 대상)
k6 run -e BASE_URL=http://localhost:8080 tests/k6/load-test.js
```

- `module-api`의 `@SpringBootTest` 5개 클래스는 테스트용 MySQL(3307)과 Redis(6380)가 떠 있어야 돕니다. `module-domain` · `module-payment` 테스트와 `module-api`의 나머지 테스트는 인프라 없이 돕니다.
- Swagger UI는 `http://localhost:8080/swagger-ui/index.html`입니다.
- QueryDSL Q클래스는 `module-domain/src/main/generated`에 생성되고 git에서 제외됩니다. Entity를 바꾼 뒤 Q클래스가 맞지 않으면 `./gradlew :module-domain:clean compileJava`로 다시 만듭니다.

## 5) 프로필과 환경변수

| 프로필 | 용도 | DB · Redis | 결제 클라이언트 |
|---|---|---|---|
| `local` (기본값) | 로컬 실행 | `localhost:3306/whiskey` · `6379` (yml에 고정) | `TossPaymentClient` (샌드박스 키) |
| `test` | Gradle 테스트, CI | `localhost:3307/whiskey_test` · `6380` | `MockPaymentClient` |
| `loadtest` | k6 부하 테스트 | 환경변수 | `MockPaymentClient` |
| `prod` | 운영 (EC2, Docker) | 환경변수 | `TossPaymentClient` |

- 프로필은 `SPRING_PROFILES_ACTIVE`로 주입합니다. 주입하지 않으면 `application.yml`의 `local`로 떨어집니다.
- 환경변수
  - `TOSS_SECRET_KEY`, `TOSS_CLIENT_KEY`: Toss를 쓰는 local · prod에서 필요합니다. 빠져도 앱은 뜨고 결제 승인 때에야 실패하므로 미리 확인합니다. Gradle 테스트는 없으면 샌드박스 테스트 키를 넣습니다.
  - `JWT_SECRET_KEY`: yml에 기본값이 커밋돼 있습니다. 운영에서는 반드시 주입합니다.
  - `DB_URL` · `DB_USERNAME` · `DB_PASSWORD` · `REDIS_HOST` · `REDIS_PORT`: loadtest · prod에서 씁니다.
- 로컬은 루트 `.env`(spring-dotenv가 읽음)로, 배포는 `docker run --env-file`로 주입합니다.
- `MockPaymentClient`는 지연 없이 항상 승인합니다. test · loadtest 결과로는 PG 지연이나 실패 경로를 확인할 수 없습니다.
- 두 결제 클라이언트의 `@Profile`은 서로 겹치지 않게 맞춰 둡니다(`{"test", "loadtest"}` ↔ `"!test & !loadtest"`). 한쪽을 바꾸면 다른 쪽도 함께 바꿉니다.

## 6) 코드 컨벤션

### 계층과 DTO
- Controller는 요청 DTO(`XxxRequest`)를 도메인 입력(`XxxCommand`)으로 바꿔 Service에 넘기고, 도메인 결과(`XxxInfo` · `XxxResult`)를 응답 DTO(`XxxResponse`)로 바꿉니다. Entity를 Controller 밖으로 내보내지 않습니다.
- DTO는 `record`로 만듭니다. 변환은 `from(...)` 정적 팩토리로 합니다.
- 요청 DTO에는 Bean Validation을 한국어 메시지와 함께 붙이고(`@NotNull(message = "재고 ID는 필수입니다.")`), Controller에서 `@Valid`로 받습니다.
- 의존성은 `@RequiredArgsConstructor`와 `private final` 필드로 주입하고, 로깅은 `@Slf4j`로 합니다.

### API
- 엔드포인트는 `/api` 아래에 두고 `ApiResponse<T>`를 반환합니다. 예: `ApiResponse.success("주문 생성에 성공했습니다.", response)`
- 새 엔드포인트에는 `@Operation(summary, description)`을 한국어로 붙입니다.
- 로그인한 회원 ID는 `@CurrentMemberId Long memberId`로 받습니다.
- 새 엔드포인트를 만들면 `SecurityConfig`에 인가 규칙을 직접 추가합니다. `anyRequest()` 규칙이 없어서 규칙에 없는 경로는 모두 403으로 거부됩니다.
- ADMIN 전용 API는 `SecurityConfig` 규칙이나 `@PreAuthorize("hasRole('ADMIN')")`로 막습니다.
- 회원 소유 리소스는 Service에서 소유자를 확인하고, 남의 것이면 `new BusinessException(CommonErrorCode.FORBIDDEN, "...")`을 던집니다. 인증만 확인하고 넘기지 않습니다.

### 예외
- 비즈니스 오류는 `module-common`의 도메인별 ErrorCode enum(`com.whiskey.exception.XxxErrorCode implements BaseErrorCode`)으로 던집니다. 예: `throw OrderErrorCode.ORDER_NOT_FOUND.exception("존재하지 않는 주문입니다.");`
- `IllegalStateException` · `IllegalArgumentException` · `RuntimeException`을 직접 던지지 않습니다. `GlobalExceptionHandler`가 모두 500으로 바꿉니다(#71에서 ErrorCode로 통일).
- 새 오류는 해당 도메인 ErrorCode에 상수를 추가하고 HTTP 상태를 고릅니다. 없음은 404, 상태 충돌은 409, 입력 오류는 400, 권한 없음은 403입니다.

### Entity
- `BaseEntity`(id IDENTITY, `create_at`, `update_at`)를 상속합니다. 논리 삭제가 필요하면 `DeleteEntity`(`deleted_at`)를 상속합니다.
- 기본 생성자는 `@NoArgsConstructor(access = AccessLevel.PROTECTED)`로 막고, 생성은 정적 팩토리(`of`)나 빌더로 합니다.
- 상태 전이는 Entity 메서드에 두고, 그 메서드 안에서 현재 상태를 검사해 ErrorCode 예외를 던집니다(`Order.confirmReservation` → `checkConfirm`). 기존 Entity에 남아 있는 클래스 레벨 `@Setter`로 상태를 바꾸지 말고 전이 메서드를 추가합니다. 새 Entity에는 `@Setter`를 붙이지 않습니다.
- enum 컬럼은 `@Enumerated(EnumType.STRING)`으로 저장합니다.

### 조회
- 동적 조건이나 커서 페이지네이션이 필요한 조회는 QueryDSL로 짭니다. `XxxRepositoryCustom` 인터페이스와 `XxxRepositoryImpl`(`JPAQueryFactory` 주입)로 나눕니다.
- 목록 API는 커서 기반 페이지네이션을 씁니다(`WhiskeyCursorResponse`, `ReviewCursorRequest` · `ReviewCursorResponse`).

## 7) 트랜잭션 · 동시성 · 외부 연동

이 프로젝트의 핵심 설계 결정입니다. 바꿀 때는 PR에 이유를 남깁니다.

- **PG 호출은 트랜잭션 밖에서 합니다.** 결제 승인은 `PaymentFacade`가 검증(트랜잭션) → PG 승인(트랜잭션 없음) → 완료 처리(트랜잭션) → 주문 확정 순서로 조율합니다. `@Transactional` 메서드 안에서 외부 API를 부르지 않습니다.
- **OSIV가 켜져 있습니다.** `spring.jpa.open-in-view`를 설정하지 않아 기본값(true)입니다. 그래서 트랜잭션 밖에서도 요청이 끝날 때까지 DB 커넥션을 쥡니다. 위스키 조회(`WhiskeyService`)는 트랜잭션 없이 OSIV에 기대 `casks`를 지연 로딩합니다. OSIV를 끄려면 먼저 조회 메서드에 `@Transactional(readOnly = true)`를 붙여야 합니다.
- **커밋 뒤의 부수 효과는 이벤트로 처리합니다.** 주문 만료 등록과 평점 집계 같은 Redis 반영은 도메인 이벤트(`record`)를 발행하고 `@TransactionalEventListener(phase = AFTER_COMMIT)` 리스너에서 처리합니다. 이 리스너에서 난 예외는 원래 요청을 롤백하지 않고 로그만 남깁니다. 실패했을 때 복구할 방법을 함께 설계합니다.
- **`@Retryable`은 트랜잭션 바깥을 감싸야 합니다.** 그래야 시도마다 새 트랜잭션이 열립니다. 같은 메서드에 `@Retryable`과 `@Transactional`을 함께 붙이면 `@EnableRetry`의 기본 순서 때문에 재시도가 바깥에 옵니다(`OrderService.createOrder`, #64). 이미 트랜잭션 안에서 호출되는 메서드에 붙이면 같은 트랜잭션 안에서만 재시도됩니다.
- **`@Recover`는 재시도 대상이 아닌 예외에도 불립니다.** 그 예외 타입을 받는 복구 메서드가 없으면 `ExhaustedRetryException`이 되어 500으로 나갑니다. `@Recover`를 둘 때는 비즈니스 예외가 원래대로 전파되는지 테스트로 확인합니다(`notRecoverable` 지정, 또는 원래 예외를 다시 던지는 복구 메서드).
- **재고 동시성**: `Stock`은 `@Version` 낙관락을 씁니다. 동시 주문 충돌(낙관락 실패 `ObjectOptimisticLockingFailureException`, InnoDB 데드락 `CannotAcquireLockException`)은 공통 상위 타입인 `ConcurrencyFailureException`으로 잡아 재시도합니다. 분산락 · 비관락 비교는 #65에서 다룹니다.
- **활동 로그**: `@ActivityLog`(+ `@TargetId`) AOP가 가로채 `@Async`(전용 스레드풀) + `REQUIRES_NEW`로 저장합니다. 로그 저장이 실패해도 본 요청에 영향이 없도록 예외를 격리합니다.
- **스케줄러**: 주문 만료(`ExpireCheckScheduler`)와 결제 보상 재시도(`RetryCheckScheduler`)가 1분마다 Redis Sorted Set을 폴링합니다. `@EnableScheduling`이 앱에 붙어 있어 `@SpringBootTest` 안에서도 돕니다.

### 코드와 문서가 어긋난 곳 (고치면 이 목록에서 지웁니다)
- `PaymentRetryService`(module-payment)는 정의만 있고 결제 승인 흐름에 연결돼 있지 않습니다. README의 "Spring Retry로 최대 3회"는 아직 코드에 없습니다.
- JWT 개발용 우회(`dev.*` 설정)가 공통 `application.yml`에서 켜져 있어 prod에도 적용됩니다. 우회 헤더 값을 새 코드 · 테스트 · 문서 · 정적 페이지에 적지 않습니다.
- README의 Swagger 주소(`/swagger-ui.html`)는 Security 규칙에 없어 403이 납니다. 실제 주소는 4)에 적었습니다.

## 8) DB 마이그레이션 (Flyway)

- 위치는 `module-api/src/main/resources/db/migration`입니다. 파일명은 `V{번호}__{snake_case 설명}.sql`이고, 지금 마지막 버전은 `V17`입니다.
- 스키마는 Flyway로만 바꿉니다. `ddl-auto`가 `none`(local)과 `validate`(test · loadtest · prod)라서, Entity를 바꾸면 같은 변경에 마이그레이션을 추가해야 test 컨텍스트가 뜹니다.
- `main`에 들어간 마이그레이션 파일은 고치지 않습니다. 바꿀 내용은 새 버전으로 추가합니다.
- 환경마다 달라야 하는 데이터(관리자 계정, 시드 데이터)는 버전 마이그레이션에 넣지 않습니다. V17은 모든 환경에서 id=3 회원을 ADMIN으로 올립니다.

## 9) 테스트

- JUnit 5 + AssertJ + Mockito를 씁니다. `@DisplayName`에는 기대 동작을 한국어로 쓰고, 메서드 이름은 `대상_상황_결과` 형태로 씁니다(`cancelOrder_다른회원_FORBIDDEN`).
- 단위 테스트는 Spring 컨텍스트 없이 `mock(...)`으로 의존성을 만들어 생성자에 넣습니다. Controller 단위 테스트는 `MockMvcBuilders.standaloneSetup`을 씁니다.
- 실제 DB · Redis가 필요한 통합 테스트는 `module-api`의 `com.whiskey.integration.<도메인>`에 `@SpringBootTest` + `@ActiveProfiles("test")`로 둡니다. 테스트용 MySQL · Redis는 모든 테스트가 함께 쓰므로, 테스트가 만든 데이터는 정리합니다.
- 버그를 고치면 그 버그를 재현하는 회귀 테스트를 함께 추가합니다(예: `PaymentControllerTest`의 paymentFail 파라미터 바인딩, #63).
- 동시성 · 재시도 테스트는 결과(성공 수, 남은 재고)뿐 아니라 재시도가 실제로 일어났는지(시도 횟수)도 단언합니다. 경합이 안 생기면 결과만으로는 통과해 버립니다.

## 10) 작업 규칙

- 답변, 코드 주석, 로그 · 예외 메시지, 문서는 한국어로 씁니다. 식별자는 영어로 씁니다.
- 커밋 · 푸시 · PR 생성 · 이슈 코멘트 · 이슈 닫기는 사용자가 요청할 때만 합니다. 기본은 코드와 테스트 변경까지입니다.
- 변경을 마치면 관련 모듈 테스트를 돌리고 결과를 알립니다. Docker가 꺼져 있어 `@SpringBootTest`를 돌리지 못했다면 돌리지 못했다고 밝힙니다.
- 시크릿은 커밋하지 않습니다. 새 키나 비밀번호는 yml에서 `${ENV_VAR}`로 참조하고, `.env.example`에 변수 이름과 설명을 추가합니다. `.env`는 커밋하지 않습니다.
- README의 "기술적 구현" 절은 설계 결정과 그 효과를 주장하는 문서입니다. 관련 코드를 바꾸면 README 서술이 여전히 맞는지 확인하고, 다르면 함께 고칩니다.

## 11) 커밋 & PR 규칙

### 커밋 메시지 형식
[Conventional Commits](https://www.conventionalcommits.org/) 형식에 한국어 제목 · 본문을 씁니다.

```
<type>(<scope>): <제목 — 한국어, 명령형>

<본문(선택) — 무엇을 왜 바꿨는지. 한국어>

<꼬리말(선택) — BREAKING CHANGE, 이슈 참조 등>
```

| type | 용도 |
|---|---|
| `feat` | 기능 추가 |
| `fix` | 버그 수정 |
| `refactor` | 동작 변경 없는 구조 개선 |
| `perf` | 성능 개선 |
| `test` | 테스트 추가/수정 |
| `docs` | 문서 |
| `build` | 빌드/의존성 (Gradle) |
| `ci` | CI/CD 설정 (GitHub Actions) |
| `chore` | 기타 잡무 |

scope(선택) 예시:
- 모듈: `api`, `domain`, `payment`, `common`
- 도메인: `auth`, `member`, `whiskey`, `review`, `order`, `stock`, `payment`, `log`, `batch`
- 그 밖: `db`(Flyway 마이그레이션), `k6`(부하 테스트), `infra`(Docker, compose, 배포)

`payment`는 모듈과 도메인을 모두 가리키므로 어느 쪽이든 `payment`로 씁니다.

### 예시

```
feat(api): loadtest 프로필 추가

prod와 같은 DB · Redis를 쓰되 결제는 MockPaymentClient로 돌려,
k6 측정이 실제 PG를 부르지 않게 한다.

Refs: #57
```

```
fix(order): 재고 예약 재시도가 트랜잭션 바깥을 감싸도록 이동

동시 주문 충돌(ConcurrencyFailureException)을 재시도할 때
시도마다 새 트랜잭션에서 재고를 다시 읽어야 한다.

Refs: #64
```

```
refactor(common): 도메인별 ErrorCode로 예외 처리 통일
```

### 원칙
- 제목은 50자 이내로, 마침표 없이 명령형으로 씁니다 ("추가한다"가 아니라 "추가").
- 한 커밋에는 논리적 변경 하나만 담습니다.
- 영어 · 코드 단어 뒤 조사는 띄우지 않고 붙여 씁니다 (`module-api에`, `Flyway를`).
- 이슈 참조는 꼬리말에 `Refs: #번호`로 씁니다. 이전 커밋처럼 제목 끝에 `(#64)`를 붙이지 않고, `feat : 제목`처럼 콜론 앞을 띄우지도 않습니다.
- `Closes` · `Fixes` 같은 이슈 자동 닫기 키워드는 쓰지 않습니다. 이슈는 확인한 뒤 직접 닫습니다.
- 시크릿 · 자격 증명은 절대 넣지 않습니다.

### 브랜치
- `feature/` · `fix/` · `refactor/` 뒤에 영어 kebab-case 설명을 붙입니다. 예: `fix/stock-reservation-retry-boundary`

### PR 제목 형식
- 커밋 제목 규칙과 같습니다. 항목이 여럿이면 가운뎃점( · )으로 잇습니다.
- 예: `fix(order): 재고 예약 재시도 경계 이동 · 동시 주문 통합 테스트 추가`

### PR 본문
- `.github/PULL_REQUEST_TEMPLATE.md`(연관 이슈 · 작업 내용 · 주요 변경사항 · 의사결정 사항 · 향후 작업 · 리뷰 요구사항)를 따릅니다.
- 의사결정 사항에는 고른 방안, 버린 대안과 그 이유, 측정했다면 측정값을 적습니다.
