# USER_ACCOUNT

## Purpose
Documents the user account domain.

Code path:

```text
weasel-core/src/main/java/wcwdfu/weasel/user/account
```

## Main Classes
- `domain/UserAccount.java`
  - Core user account information.
  - Stores Google identity, email, nickname, name, profile image, status, role, and last login time.
- `domain/UserStatus.java`
  - `ACTIVE`: normal account.
  - `DORMANT`: long-term inactive account.
  - `SUSPENDED`: account suspended by operation policy.
  - `DELETED`: withdrawn or deleted account.
- `domain/UserRole.java`
  - `USER`, `ADMIN`.
- `infra/UserAccountRepository.java`
  - Looks up users by `googleSub`.
- `service/UserAccountService.java`
  - Upserts users after Google OAuth login.
  - Creates a default credit wallet for new users.

## DB Table
- `user_account`

Key constraints:
- `google_sub` unique
- `email` unique
- `status` check: `ACTIVE`, `DORMANT`, `SUSPENDED`, `DELETED`
- `role` check: `USER`, `ADMIN`

## Relationship With Auth
The `auth` package owns the OAuth login flow.

Actual user creation and updates are delegated to `UserAccountService.upsertGoogleUser(...)`.

## Current API
- `GET /api/v1/auth/me`
  - Returns the current user's basic profile, token balance, and identity verification state.

## Remaining Work
- Dormant account transition policy.
- Withdrawal/deletion policy.
- Suspended-account login and usage restrictions.
- Decide whether `/me` should expose account `role` and `status`.
