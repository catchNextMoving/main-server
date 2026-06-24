# User Domain Overview

## Purpose
This is the index document for the user domain.

## Detail Documents
- `DOCS/eng/user/account.md`
  - User account, Google OAuth user upsert, account status and role.
- `DOCS/eng/user/identity.md`
  - Korean PortOne identity verification, CI-based identity matching, free-trial duplicate prevention.
- `DOCS/eng/user/credit.md`
  - Token wallet, token ledger, trial grant, search debit, and purchase credit records.
- `DOCS/eng/payment/payment.md`
  - Planned payment, top-up, cancellation, and refund domain.

## Related Documents
- `DOCS/eng/auth/AUTH_AND_TRIAL_POLICY.md`
- `DOCS/eng/auth/front/FRONTEND_AUTH_INTEGRATION.md`
- `DOCS/eng/SESSION_HANDOFF.md`

## Current Core Policies
- New users start with `tokenBalance = 0`.
- The 3 free trial tokens are not granted immediately on sign-up.
- For Korea, `TRIAL_GRANT +3` is granted only when `identity_verification_detail_kr.ci_hash` is new.
- The trial grant policy is confirmed as one grant per CI.
- `phone_hash` is an auxiliary lookup/audit value, not the identity matching key.
- Payment transaction records and token ledger records are separate.
