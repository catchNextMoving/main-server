# Admin User Statistics and Directory API

This read-only contract provides user statistics, usage counts, and user selection for trading-journal entitlement management. Only an authenticated `ADMIN` may call it. Unauthenticated requests receive `401`; authenticated non-admin users receive `403`.

## Global user statistics

`GET /api/v1/admin/users/statistics`

```json
{
  "asOf": "2026-09-28T03:00:00Z",
  "loginUserCountLast7Days": 12,
  "loginUserCountLast30Days": 25,
  "newUserCountLast7Days": 4,
  "totalUserCount": 100
}
```

- `asOf` is the server reference instant. The rolling 7-day and 30-day windows include both boundaries and exclude future login/signup timestamps.
- Login counts count distinct accounts using `last_login_at`, not visits or activity within an existing session. Label these **recently logged-in users** in the UI. No last-activity tracking is provided.
- New users have `created_at` within the last 7 days.
- Global statistics and the directory include every `user_account`, including administrators, test accounts, and `DORMANT | SUSPENDED | DELETED` accounts. Directory search does not filter global statistics.
- Response timestamps use UTC ISO 8601. Timestamp-without-time-zone columns in the user table are interpreted as UTC.

## User page

`GET /api/v1/admin/users?query=&page=1&size=20`

- `query` is optional, trimmed, and an empty value lists all users.
- Optional `lastLoginFrom` and `lastLoginTo` filter the last login instant with inclusive boundaries. They accept ISO 8601 instants with UTC `Z` or an explicit offset.
- Omitting both preserves the unfiltered directory. A start without an end uses the server query instant as the end; an end without a start has no lower bound. A reversed period, malformed timestamp, or timestamp without an offset returns `400 ADMIN_USER_INVALID_REQUEST`.
- Email, nickname, and name use case-insensitive substring matching.
- `%`, `_`, and `\` are treated as literal user input, not SQL wildcards.
- `page` is one-based and `size` accepts 1 through 100.
- Stable ordering is `user_account.id DESC`. A page beyond the end returns empty `items` with unchanged total metadata.
- The response includes identifying information, status, signup/login times, tiers, and usage counts. It excludes Google subject, phone number, picture URL, and authentication data.

To retrieve all users who logged in within the last 7 days, use the statistics response's `asOf` as the end and exactly 7 days earlier as the start. The same approach applies to 30 days.

```text
GET /api/v1/admin/users?lastLoginFrom=2026-09-21T03:00:00Z&lastLoginTo=2026-09-28T03:00:00Z&page=1&size=20
```

Search and login-period predicates combine with AND. `items`, `totalItems`, `totalPages`, `hasPrevious`, and `hasNext` all describe the filtered directory. Preserve the same timestamps across pages and reset to the first page when filters change. Do not filter only the current frontend page or download every account page.

Fixed timestamps align the period, not a historical database snapshot. Last-login updates between reads can change membership relative to earlier statistics; use the directory response's `totalItems` for its current total.

```json
{
  "items": [{
    "userId": 7,
    "email": "user@example.com",
    "nickname": "nickname",
    "name": "Kim",
    "role": "USER",
    "searchAccountTier": "PAID",
    "effectiveJournalTier": "FREE",
    "status": "ACTIVE",
    "createdAt": "2026-09-21T03:00:00Z",
    "lastLoginAt": "2026-09-28T03:00:00Z",
    "searchRequestCount": 11,
    "communityPostCount": 2,
    "communityCommentCount": 3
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

- `status`: `ACTIVE | DORMANT | SUSPENDED | DELETED`.
- `createdAt`, `lastLoginAt`: signup and last Google login instants. Reading the directory does not update them.
- `searchRequestCount`: all persisted search requests for the account, including success, failure, cancellation, and requests in deleted chat threads. Calls rejected before persistence, result reads, and SSE calls do not count.
- `communityPostCount`: authored posts with `deleted_at IS NULL`, across all categories.
- `communityCommentCount`: authored, non-deleted comments including replies; comments on deleted posts are also excluded.
- Missing activity is `0`. The login period selects accounts; their search/post/comment counts still cover all currently retained records rather than only that login period.

## Query cost

The user page is selected first. Activity counts and the two independent tiers are fetched in batches limited to its account IDs. Empty pages perform no follow-up queries. The query avoids directly joining multiple activity tables and does not issue individual tier queries per account.

Global statistics use one aggregate query over the user table without caching. Sorting by usage count and global aggregation of all account activity are not provided. Counting retained records still costs more as activity grows; decide whether to introduce stored counters using measured workload and execution plans.

Invalid page, size, or parameter formats return `400 ADMIN_USER_INVALID_REQUEST`. Authentication uses the existing `ADMIN_AUTHENTICATION_REQUIRED` code and authorization uses `ADMIN_PERMISSION_REQUIRED`.
