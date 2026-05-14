# SESSION_HANDOFF

## 현재 프로젝트 상태
프로젝트: `catchnexttrading` / 백엔드 코드베이스: `weasel`

백엔드는 Spring Boot 멀티모듈 구조다. 현재 실행 서버는 API 서버(`weasel-api`)와 batch 서버(`weasel-batch`)이며, 공통 도메인과 영속성 코드는 `weasel-core`에 둔다.

Google OAuth 로그인, 사용자 계정 생성, 토큰 지갑/원장 기반, 한국 PortOne 본인인증 기반은 구현되어 있다.

PortOne 본인인증은 사업자 등록과 PortOne 채널 계약이 필요하므로 실제 연동 검증은 보류 상태다. 다음 우선순위는 Binance 과거 차트 데이터 수집 스키마와 batch job 구현이다.

## 완료된 주요 작업
- Google OAuth2 로그인 연동.
- Google `sub` 기준 사용자 upsert.
- Google OIDC 로그인 흐름에서도 upsert가 실행되도록 `CustomOidcUserService` 추가.
- 로그인 성공 후 프론트엔드 `/auth/callback`으로 redirect.
- 현재 사용자 조회 API 추가: `GET /api/v1/auth/me`.
- 로그아웃 API 추가: `POST /api/v1/auth/logout`.
- 로그아웃 성공 응답은 `204 No Content`.
- CORS는 `app.frontend.base-url` 기준 origin과 credentials를 허용한다.
- 계정 도메인 기반:
  - `UserAccount`
  - `UserRole`
  - `UserStatus`
  - `UserAccountService`
- 크레딧 지갑/원장 기반:
  - `UserCreditWallet`
  - `UserCreditLedger`
  - `UserCreditLedgerType`
- 본인인증 기반:
  - `UserIdentityVerification`
  - `IdentityVerificationDetailKr`
  - PortOne 본인인증 prepare/complete API.
- 토큰 모델:
  - 신규 회원은 `tokenBalance = 0`으로 시작한다.
  - 한국 본인인증 완료 후 `ci_hash`가 최초인 경우에만 `TRIAL_GRANT +3`을 지급한다.
- Flyway migration:
  - `V1__create_user_domain_tables.sql`
- 멀티모듈 구조:
  - `weasel-api`
  - `weasel-batch`
  - `weasel-core`

## 주요 API
### 로그인 시작
```text
GET /oauth2/authorization/google
```

### Google OAuth callback
```text
/login/oauth2/code/google
```

로컬 redirect URI 예시:

```text
http://localhost:8080/login/oauth2/code/google
```

### 현재 사용자 조회
```text
GET /api/v1/auth/me
```

세션 쿠키 기반이므로 프론트엔드 요청에는 credentials가 포함되어야 한다.

### 로그아웃
```text
POST /api/v1/auth/logout
```

성공:

```text
204 No Content
```

### 한국 PortOne 본인인증
```text
POST /api/v1/identity-verifications/kr/portone/prepare
POST /api/v1/identity-verifications/kr/portone/complete
```

## 관련 문서
- `DOCS/ko/architecture/module-structure_ko.md`
- `DOCS/ko/architecture/database-migration_ko.md`
- `DOCS/ko/batch/binance-market-data-ingestion_ko.md`
- `DOCS/ko/market/market-data-schema_ko.md`
- `DOCS/ko/market/kline-candle_ko.md`
- `DOCS/ko/user/overview_ko.md`
- `DOCS/ko/auth/AUTH_AND_TRIAL_POLICY_ko.md`
- `DOCS/ko/front/FRONTEND_AUTH_INTEGRATION_ko.md`

## 검증 상태
- `.\gradlew.bat assemble -x test` 통과.
- 전체 테스트는 로컬 PostgreSQL 테스트 DB 설정과 DB 상태에 의존한다.

## 남은 작업
- Binance 과거 차트 데이터 스키마 migration 추가.
- `weasel-core`에 market/candle entity와 repository 추가.
- `weasel-batch`에 Binance ZIP 다운로드, CSV 파싱, candle 적재 job 추가.
- 차트 이미지 입력, 분석 서버 연동, 유사 구간 검색 API 설계.
- 검색 실행 시 토큰 차감 서비스 구현.
- 검색 차감 idempotency key 설계.
- 결제/충전 도메인 구현.
