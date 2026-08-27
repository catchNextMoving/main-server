# SESSION_HANDOFF

## Current Project State
Project: `catchnexttrading` / backend codebase: `weasel`

The backend is a Spring Boot multi-module application. The executable runtimes are the API server (`weasel-api`) and batch server (`weasel-batch`), with shared domain and persistence code in `weasel-core`.

Google OAuth login, user account creation, token wallet/ledger foundations, and Korean PortOne identity verification scaffolding are in place.

PortOne identity verification requires business registration and a PortOne channel contract, so real integration verification is on hold. Recent backend work focused on Binance historical candle ingestion and the market data read APIs used by the frontend chart page.

## Completed Work
- Google OAuth2 login integration.
- User upsert by Google `sub`.
- `CustomOidcUserService` added so the OIDC login flow also runs user upsert.
- Successful login redirects to frontend `/auth/callback`.
- Current-user API added: `GET /api/v1/auth/me`.
- Logout API added: `POST /api/v1/auth/logout`.
- Logout returns `204 No Content`.
- CORS configured from `app.frontend.base-url` with credentials enabled.
- Account domain foundations:
  - `UserAccount`
  - `UserRole`
  - `UserStatus`
  - `UserAccountService`
- Credit wallet/ledger foundations:
  - `UserCreditWallet`
  - `UserCreditLedger`
  - `UserCreditLedgerType`
- Identity verification foundations:
  - `UserIdentityVerification`
  - `IdentityVerificationDetailKr`
  - PortOne identity verification prepare/complete APIs.
- Token model:
  - New users start with `tokenBalance = 0`.
  - Korean identity verification grants `TRIAL_GRANT +3` only when `ci_hash` is new.
- Flyway migration:
  - `V1__create_user_domain_tables.sql`
- Multi-module structure:
  - `weasel-api`
  - `weasel-batch`
  - `weasel-core`
- `.env` loading:
  - `spring-dotenv`
  - `META-INF/spring.factories` registers `DotenvApplicationInitializer`.
- Market data read APIs:
  - `GET /api/v1/market/catalog`
  - `GET /api/v1/market/candles`
  - Candle lookup uses `listingId + timeframe + startTime + endTime`.
  - Candle time values use UTC epoch seconds in API payloads.
  - Candle range queries reject ranges estimated to exceed 5,000 candles.
- Payment domain:
  - One-time token payment prepare/confirm/refund APIs.
  - PortOne webhook receive/verify/dispatch flow.
  - Subscription prepare/start/cancel/change-plan/status APIs.

## Main APIs
### Start Login
```text
GET /oauth2/authorization/google
```

### Google OAuth Callback
```text
/login/oauth2/code/google
```

Local redirect URI example:

```text
http://localhost:8080/login/oauth2/code/google
```

### Current User
```text
GET /api/v1/auth/me
```

This uses a session cookie. Frontend requests must include credentials.

### Logout
```text
POST /api/v1/auth/logout
```

Success:

```text
204 No Content
```

### Korean PortOne Identity Verification
```text
POST /api/v1/identity-verifications/kr/portone/prepare
POST /api/v1/identity-verifications/kr/portone/complete
```

## Relevant Documents
- `DOCS/eng/architecture/module-structure.md`
- `DOCS/eng/architecture/database-migration.md`
- `DOCS/eng/batch/binance-market-data-ingestion.md`
- `DOCS/eng/market/market-data-schema.md`
- `DOCS/eng/market/kline-candle.md`
- `DOCS/eng/market/front/market-data-api.md`
- `DOCS/eng/user/overview.md`
- `DOCS/eng/user/account.md`
- `DOCS/eng/user/identity.md`
- `DOCS/eng/user/credit.md`
- `DOCS/eng/payment/payment.md`
- `DOCS/eng/auth/AUTH_AND_TRIAL_POLICY.md`

## Verification State
- `.\gradlew.bat assemble -x test` passes.
- `.\gradlew.bat smallTest` passes without Docker; medium tests require the configured PostgreSQL and Redis.
- `.\gradlew.bat test` remains the full-suite selector.
- Explicit `TEST_DB_*` environment variables take precedence; local Gradle runs otherwise load `DB_LOCAL_*` from the root `.env` file.

## Remaining Work
- Add failed-file retry flow for Binance ingestion.
- Add file claiming with `FOR UPDATE SKIP LOCKED` for parallel batch workers.
- Add `symbols=ALL`, `intervals=ALL`, and optional date filters to Binance discovery.
- Optionally filter market catalog symbols/timeframes by actual imported candle availability.
- Verify chart image search end-to-end with the live search engine and harden remaining failure mappings.
- Confirm PortOne response fields with real credentials. This is on hold until business registration and channel contracting are available.
- Implement token debit service for search execution.
- Design idempotency key for search debit.
- Add user suspension, dormant, withdrawal, and deletion policies.
