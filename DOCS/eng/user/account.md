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
  - Stores Google identity, email, service nickname, Google name, payment contact number, profile image, status, role, and last login time.
  - A nickname can be changed after seven days have elapsed since the previous change.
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

## Account Tier
`AccountTier` defines `FREE` / `PAID` independently of the account role (`USER` / `ADMIN`).
`UserAccountTierService.resolve(userId)` derives it from existing subscriptions without duplicating it in `user_account`.

- As with current-subscription lookup, select the subscription with the latest period end among `ACTIVE`, `CANCELED`, and `PAST_DUE`, breaking ties by the highest ID. A pending checkout does not hide existing access.
- The admin directory uses `resolveAll(userIds, asOf)` to resolve page accounts in a batch with the same selection and access policy.
- `UserSubscription.hasAccessAt(now)` grants `PAID` for `ACTIVE` or `CANCELED` subscriptions whose period end is strictly after the current time.
- No subscription, an expired period, `PAST_DUE`, or a missing period end yields `FREE`. One-time token purchases, token balance, and admin role do not grant paid tier.
- Both `GET` and `PATCH /api/v1/auth/me` return uppercase `FREE` / `PAID` in `accountTier`. Profile updates cannot set the tier.
- Search admission stores the resolved tier in `chart_search_request.account_tier`. In-flight searches and retries retain this snapshot; subscription changes affect new searches.

## DB Table
- `user_account`

Key constraints:
- `google_sub` unique
- `email` unique
- `nickname`: 1 to 15 characters with spaces allowed and unique without regard to letter case. New accounts use at most the first 15 characters before `@`; a numeric suffix is added within the 15-character limit when needed.
- `contact_phone_e164`: nullable unverified payment contact validated against its national numbering plan and normalized to E.164.
- `nickname_changed_at`: time of the latest user-initiated nickname change. The initial default does not consume the change window.
- `status` check: `ACTIVE`, `DORMANT`, `SUSPENDED`, `DELETED`
- `role` check: `USER`, `ADMIN`

## Relationship With Auth
The `auth` package owns the OAuth login flow.

Actual user creation and updates are delegated to `UserAccountService.upsertGoogleUser(...)`.
Google login refreshes email, name, and profile image without overwriting the service nickname.

## Current API
- `GET /api/v1/auth/me`
  - Returns the current user's profile, payment contact, next nickname-change time, token balance, and identity verification state.
- `PATCH /api/v1/auth/me`
  - Updates at least one of `nickname` and `phoneNumber`.
  - Nicknames can be changed once every seven days. A duplicate nickname returns `409 NICKNAME_ALREADY_EXISTS` without consuming the change window. Contact-number updates do not require separate identity verification.

`contact_phone_e164` is unverified customer contact data sent with KG Inicis payment requests. It is
separate from the verified `identity_verification_detail_kr.phone_e164` value and must not be treated
as proof of phone ownership.

## Remaining Work
- Dormant account transition policy.
- Withdrawal/deletion policy.
- Suspended-account login and usage restrictions.
