# Admin User Directory API

This read-only contract lets an administrator safely select a user for trading-journal entitlement management. Only an authenticated `ADMIN` may call it. Unauthenticated requests receive `401`; authenticated non-admin users receive `403`.

## User page

`GET /api/v1/admin/users?query=&page=1&size=20`

- `query` is optional, trimmed, and an empty value lists all users.
- Email, nickname, and name use case-insensitive substring matching.
- `%`, `_`, and `\` are treated as literal user input, not SQL wildcards.
- `page` is one-based and `size` accepts 1 through 100.
- Stable ordering is `user_account.id DESC`. A page beyond the end returns empty `items` with unchanged total metadata.
- The response exposes only email, nickname, name, and role for target identification. It excludes Google subject, phone number, picture URL, and authentication data.

```json
{
  "items": [{
    "userId": 7,
    "email": "user@example.com",
    "nickname": "nickname",
    "name": "Kim",
    "role": "USER",
    "searchAccountTier": "PAID",
    "effectiveJournalTier": "FREE"
  }],
  "page": 1,
  "size": 20,
  "totalItems": 1,
  "totalPages": 1,
  "hasPrevious": false,
  "hasNext": false
}
```

`searchAccountTier` is the existing `FREE | PAID` value resolved by `UserAccountTierService`. `effectiveJournalTier` is the independent `FREE | PAID` value resolved by `TradingJournalPolicyService`, including the `ADMIN` role and journal entitlement. The two tiers are never converted into or combined with each other.

Invalid page, size, or parameter formats return `400 ADMIN_USER_INVALID_REQUEST`. Authentication uses the existing `ADMIN_AUTHENTICATION_REQUIRED` code and authorization uses `ADMIN_PERMISSION_REQUIRED`.
