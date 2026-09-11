# AUTH_AND_TRIAL_POLICY

## Purpose
Define authentication and free-trial rules for similarity search, including abuse prevention for repeated sign-up attempts.

## Current Product Decision
- Similarity search is available to logged-in members only.
- Login provider (initial): Google OAuth only.
- Each eligible user can receive 3 trial tokens after the required verification step is completed.
- After free usage is exhausted, search is treated as paid/credit-based usage.

## Identity Rules
- Primary account identity key: Google `sub` claim (stable provider user ID).
- Email is not a primary uniqueness key and is used only as supporting metadata.
- Do not grant free credits based on email alone.

## Free-Trial Grant Rules
- Base rule: 3 trial tokens per eligible user after verification.
- Trial grant decision must consider multiple signals, not account ID only.
- For Korean identity verification, the free-trial uniqueness key is `ci_hash`.
- Even if the same person creates multiple Google accounts, trial tokens are granted only once per CI.
- At minimum, evaluate:
  - account identity (`google_sub`)
  - verified identity key (`ci_hash`)
  - device fingerprint (best-effort, privacy-aware hash)
  - IP/ASN velocity and sign-up/search frequency

## Abuse Prevention Strategy (Layered)
1. Account-level controls
   - Require login for all search requests.
   - Accounts with database role `USER` have a default quota of 20 accepted searches in the preceding 60 minutes, regardless of subscription. `ADMIN` is exempt from the time-based quota only.
   - See the [chat integration contract](../chat/front/frontend-chat-integration.md#user-account-search-rate-limit) for counting, error responses and configuration.

2. Environment-level controls
   - Track high-velocity sign-up/search patterns from same IP/ASN/device fingerprint.
   - Limit or block trial grants for suspicious repeated environments.

3. Bot/friction controls
   - Require CAPTCHA when risk is medium or traffic pattern is bot-like.

4. Strong verification controls
  - Require phone verification to claim trial tokens.
   - Confirmed Korean trial uniqueness unit: one CI -> one trial grant.
   - Phone number is used only as an auxiliary lookup/audit signal because it can change or be recycled.
   - Use anti-VOIP / disposable-number checks when provider supports it.

## Risk-Based Decision Policy
- Low risk: grant trial immediately.
- Medium risk: require CAPTCHA and/or cooldown before trial grant.
- High risk: require phone verification or deny trial grant.

## Rollout Plan
### Phase 1 (MVP)
- Google OAuth login required for search.
- Trial token grant is prepared, but can be gated by verification/risk checks.
- Basic account/IP/device rate limits.
- CAPTCHA support for suspicious bursts.

### Phase 2 (Hardening)
- Phone verification required to receive 3 trial tokens.
- Trial grant uniqueness anchored to verified CI.
- Stronger ASN/device risk scoring and automated trial-grant suppression.

### Phase 3 (Optional Advanced Control)
- For high-risk cohorts, require payment method verification before granting trial.

## Logging / Audit Requirements
- Log trial grant decisions and reason codes (granted, capped, denied, challenged).
- Log risk signals used in decisions (account, device, IP/ASN, velocity indicators).
- Log CAPTCHA and phone verification outcomes.
- Keep audit logs queryable for abuse investigation.

## Privacy / Compliance Notes
- Device fingerprinting should be minimized and hashed; avoid storing raw high-entropy identifiers where possible.
- Define retention period for abuse/risk logs.
- Publish transparent user-facing policy text for verification and anti-abuse checks.
