# USER_DOMAIN_IMPLEMENTATION

## 목적
현재까지 구현된 사용자 도메인, Google OAuth 로그인 연동, 토큰 지갑 구조, Flyway 기반 DB 스키마 관리 상태를 정리한다.

이 문서는 이후 검색 토큰 차감, 휴대폰 인증, 결제/충전 기능을 구현할 때 현재 구조를 빠르게 파악하기 위한 기준 문서다.

## 현재 구현 범위
- Google OAuth2 로그인 지원.
- Google `sub` 값을 사용자 고유 식별자로 사용.
- 로그인 성공 시 `user_account` 기준으로 회원 정보를 upsert.
- 신규 회원 생성 시 `user_credit_wallet`을 함께 생성.
- 신규 회원의 최초 토큰 잔액은 0이다.
- 무료 체험 토큰 3개는 회원가입 즉시 지급하지 않고, 휴대폰 인증 등 지급 조건이 완료된 뒤 `TRIAL_GRANT`로 지급하는 방향이다.
- 사용자/토큰/전화번호 인증 관련 JPA 엔티티와 Repository 추가.
- Flyway를 통한 초기 DB 스키마 생성.
- `.env` 기반 로컬 환경변수 로딩 지원.

## 주요 코드 위치
### 인증
- `src/main/java/wcwdfu/weasel/global/config/SecurityConfig.java`
  - Spring Security 설정.
  - 공개 API와 인증 필요 API를 분리.
  - OAuth2 로그인에 `CustomOAuth2UserService` 연결.

- `src/main/java/wcwdfu/weasel/auth/service/CustomOAuth2UserService.java`
  - Google OAuth 사용자 정보를 로드.
  - 필수 값: `sub`, `email`, `name`.
  - 로그인 성공 시 `UserAccountService.upsertGoogleUser(...)` 호출.

- `src/main/java/wcwdfu/weasel/auth/service/UserAccountService.java`
  - `google_sub` 기준 사용자 조회/생성/갱신.
  - 신규 사용자 생성 시 기본 `UserCreditWallet` 생성.

- `src/main/java/wcwdfu/weasel/auth/api/AuthController.java`
  - `GET /api/v1/auth/me`
  - 로그인된 사용자의 기본 프로필 정보를 반환.

### 사용자 도메인
- `src/main/java/wcwdfu/weasel/user/domain/UserAccount.java`
  - 사용자 핵심 계정 정보.
  - Google 식별자, 이메일, 닉네임, 이름, 프로필 이미지, 상태, 권한, 마지막 로그인 시각을 보관.

- `src/main/java/wcwdfu/weasel/user/domain/UserCreditWallet.java`
  - 사용자별 현재 토큰 잔액.
  - 필드: `tokenBalance`.
  - 신규 생성 기본값: `tokenBalance = 0`.
  - `version` 필드를 사용해 이후 차감 로직에서 낙관적 락을 사용할 수 있게 준비.

- `src/main/java/wcwdfu/weasel/user/domain/UserCreditLedger.java`
  - 토큰 변동 이력 원장.
  - 무료 지급, 검색 차감, 결제 충전, 운영자 조정, 환불 등의 이력을 남기기 위한 테이블.
  - `amount`와 `balanceAfter`는 정수 토큰 수로 저장한다.

- `src/main/java/wcwdfu/weasel/user/domain/UserPhoneVerification.java`
  - 휴대폰 인증 정보.
  - `phoneE164`는 국제번호 형식 저장을 전제로 하며, 현재 unique 제약이 걸려 있다.
  - “휴대폰 번호 1개당 무료 체험 1회” 정책을 구현하기 위한 기반.

### Repository
- `UserAccountRepository`
- `UserCreditWalletRepository`
- `UserCreditLedgerRepository`
- `UserPhoneVerificationRepository`

위 파일들은 `src/main/java/wcwdfu/weasel/user/infra` 패키지에 있다.

## DB 스키마
초기 스키마는 Flyway 마이그레이션 파일로 관리한다.

- `src/main/resources/db/migration/V1__create_user_domain_tables.sql`

생성 테이블:
- `user_account`
- `user_credit_wallet`
- `user_credit_ledger`
- `user_phone_verification`

주요 제약:
- `user_account.google_sub` unique
- `user_account.email` unique
- `user_credit_wallet.user_id` unique
- `user_phone_verification.phone_e164` unique
- `user_credit_ledger.user_id, created_at desc` 인덱스
- `user_credit_ledger.reference_type, reference_id` 인덱스

## 토큰 모델 의도
`UserCreditWallet`은 현재 토큰 잔액만 빠르게 읽기 위한 테이블이다.

무료 토큰과 유료 토큰은 wallet에서 분리하지 않는다.  
대신 토큰이 왜 증가/감소했는지는 `UserCreditLedger.type`으로 구분한다.

예상 사용 예시는 다음과 같다.

- `TRIAL_GRANT`: 휴대폰 인증 등 조건 충족 후 무료 체험 토큰 3개 지급.
- `SEARCH_DEBIT`: 검색 실행으로 토큰 차감.
- `PURCHASE_CREDIT`: 결제 후 유료 토큰 충전.
- `ADJUSTMENT`: 운영자 수동 조정.
- `REFUND`: 환불 또는 복구.

차감/지급 로직 구현 시에는 `wallet` 갱신과 `ledger` 기록을 같은 트랜잭션에서 처리해야 한다.

## 설정 파일 구조
- `src/main/resources/application.properties`
  - 공통 설정.
  - 기본 프로파일: `local`.
  - Flyway 활성화.
  - JPA ddl-auto: `validate`.
  - Google OAuth 공통 설정.

- `src/main/resources/application-local.properties`
  - 로컬 PostgreSQL datasource 설정.
  - `.env`의 `DB_LOCAL_*` 값을 참조.

- `src/main/resources/application-prod.properties`
  - 운영 PostgreSQL datasource 설정.
  - `.env` 또는 배포 환경변수의 `DB_*` 값을 참조.

- `src/test/resources/application.properties`
  - 테스트 PostgreSQL datasource 설정.
  - `.env`의 `TEST_DB_*` 값을 참조.

## .env 로딩 관련 주의
`me.paulschwarz:spring-dotenv`는 현재 프로젝트에서 의존성만 추가하면 자동으로 `.env`를 읽지 않았다.

원인은 라이브러리의 `DotenvApplicationInitializer`가 자동 등록되지 않았기 때문이다.

이를 해결하기 위해 다음 파일을 추가했다.

- `src/main/resources/META-INF/spring.factories`

내용:

```properties
org.springframework.context.ApplicationContextInitializer=\
me.paulschwarz.springdotenv.spring.DotenvApplicationInitializer
```

이 설정이 있어야 `application-local.properties`의 `${DB_LOCAL_URL}` 같은 placeholder가 DataSource/Flyway 초기화 전에 정상 치환된다.

## 현재 필요한 .env 키
로컬 실행:

```properties
DB_LOCAL_URL=jdbc:postgresql://localhost:5432/weasel
DB_LOCAL_USERNAME=weasel_user
DB_LOCAL_PASSWORD=...
```

테스트 실행:

```properties
TEST_DB_URL=jdbc:postgresql://localhost:5432/weasel_test
TEST_DB_USERNAME=weasel_user
TEST_DB_PASSWORD=...
```

Google OAuth:

```properties
GOOGLE_CLIENT_ID=...
GOOGLE_CLIENT_SECRET=...
```

## 아직 구현되지 않은 것
- 휴대폰 인증 완료 시 `TRIAL_GRANT +3` 지급.
- 검색 실행 시 토큰 차감.
- `UserCreditLedger`에 실제 지급/차감 기록 생성.
- 중복 차감 방지를 위한 idempotency key.
- 휴대폰 인증 API 및 외부 인증 provider 연동.
- 무료 체험 지급 리스크 판단 로직.
- 결제/충전 로직.
- 사용자 탈퇴/정지 정책.

## 다음 구현 권장 순서
1. 토큰 지급/차감 서비스 구현.
2. 휴대폰 인증 완료 시 최초 체험 토큰 3개 지급.
3. 검색 요청 단위 idempotency key 설계.
4. `GET /api/v1/auth/me`에 현재 토큰 잔액 포함.
5. 무료 체험 지급 정책을 phone verification과 연결.

