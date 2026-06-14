# USER_IDENTITY

## Purpose
Documents the user identity verification domain.

Code path:

```text
weasel-api/src/main/java/wcwdfu/weasel/user/identity
weasel-core/src/main/java/wcwdfu/weasel/user/identity
```

## Main Classes
- `domain/UserIdentityVerification.java`
  - Common identity verification record.
  - Stores `jurisdictionCode`, `verificationType`, `status`, `provider`, and `providerRef`.
- `domain/IdentityVerificationDetailKr.java`
  - Korea-specific identity verification detail.
  - Stores `phoneE164`, `phoneHash`, `ciHash`, `diHash`, and `carrier`.
- `service/KrIdentityVerificationService.java`
  - API module service.
  - Handles Korean PortOne verification completion.
  - Checks existing verification by `ciHash`.
  - Grants `TRIAL_GRANT +3` only for a new identity.
- `infra/PortOneIdentityVerificationClient.java`
  - API module infrastructure.
  - Fetches verification results from the PortOne REST API.
- `service/IdentityHashService.java`
  - API module service.
  - Hashes CI, DI, and phone values with HMAC-SHA256.

## DB Tables
- `user_identity_verification`
- `identity_verification_detail_kr`

Key constraints:
- `user_identity_verification.provider, provider_ref` unique
- `identity_verification_detail_kr.verification_id` unique
- `identity_verification_detail_kr.ci_hash` unique
- `identity_verification_detail_kr.phone_hash` index

## Korean Identity Policy
- Identity matching is based on `ci_hash`.
- Free-trial duplicate prevention is also based on `ci_hash`.
- Trial tokens are granted only once per CI.
- `phone_hash` is an auxiliary lookup/audit value and is not unique.
- The backend does not trust the frontend success result. It fetches the verification result from PortOne directly.
- The prepare step creates a `PENDING` verification record, and the complete step checks that the record belongs to the current logged-in user.

## APIs
### Prepare Verification
```text
POST /api/v1/identity-verifications/kr/portone/prepare
```

Response:

```json
{
  "storeId": "...",
  "channelKey": "...",
  "identityVerificationId": "identity-verification-..."
}
```

### Complete Verification
```text
POST /api/v1/identity-verifications/kr/portone/complete
```

Request:

```json
{
  "identityVerificationId": "identity-verification-..."
}
```

## Environment Variables
```properties
PORTONE_API_SECRET=...
PORTONE_STORE_ID=...
PORTONE_IDENTITY_CHANNEL_KEY=...
IDENTITY_HASH_SECRET=...
```

## Remaining Work
- Verify final PortOne response fields against real credentials. This is on hold until business registration and PortOne channel contracting are available.
- Refine domain response details for failed and expired verification attempts.
- Add trial-grant risk checks.
- Add country-specific detail tables for global expansion.
