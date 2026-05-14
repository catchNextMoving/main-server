# SESSION_HANDOFF

## Current Project State
Project: `catchnexttrading` / backend codebase: `weasel`

The backend is a Spring Boot multi-module application. The executable runtimes are the API server (`weasel-api`) and batch server (`weasel-batch`), with shared domain and persistence code in `weasel-core`.

Google OAuth login, user account creation, token wallet/ledger foundations, and Korean PortOne identity verification scaffolding are in place.

PortOne identity verification requires business registration and a PortOne channel contract, so real integration verification is on hold. The next priority is the Binance historical chart data schema and batch ingestion job.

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
- `DOCS/eng/user/overview.md`
- `DOCS/eng/user/account.md`
- `DOCS/eng/user/identity.md`
- `DOCS/eng/user/credit.md`
- `DOCS/eng/user/payment.md`
- `DOCS/eng/auth/AUTH_AND_TRIAL_POLICY.md`

## Verification State
- `.\gradlew.bat assemble -x test` passes.
- Full tests depend on local PostgreSQL connection information and DB state.

## Remaining Work
- Add Binance historical chart data schema migrations.
- Add market/candle entities and repositories to `weasel-core`.
- Add Binance ZIP download, CSV parsing, and candle import jobs to `weasel-batch`.
- Design chart image input, analysis-server integration, and similar-section search APIs.
- Confirm PortOne response fields with real credentials. This is on hold until business registration and channel contracting are available.
- Implement token debit service for search execution.
- Design idempotency key for search debit.
- Add payment/top-up domain.
- Add user suspension, dormant, withdrawal, and deletion policies.
