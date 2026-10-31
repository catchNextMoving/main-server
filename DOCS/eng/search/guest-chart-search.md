# Guest landing-page chart search

Guest search accepts one image and returns the final outcome in one HTTP response.
It creates no account, chat, message, search-request or result database records.
The member workspace continues using its existing persistent search and SSE/polling contract.

## API contract

1. Call `GET /api/v1/public/chart-search/session` with credentials to initialize the guest and SPA CSRF cookies.
2. Call `POST /api/v1/public/chart-search` with credentials, the existing `X-XSRF-TOKEN` header,
   and exactly one multipart file named `image`. Let FormData set its content type and boundary.
3. Render the final response in page memory. There is no result lookup, progress, continuation or restore endpoint.

Both endpoints use `Cache-Control: no-store`. Initialization does not consume quota or create an HTTP session.

The initialization response contains:
```json
{
  "cookieMaxRequests": 10,
  "ipMaxRequests": 10,
  "windowSeconds": 3600,
  "timeoutSeconds": 120,
  "maxImageBytes": 8388608,
  "maxPixelCount": 16000000
}
```

`WEASEL_GUEST` is a random UUID cookie with HttpOnly, SameSite=Lax, Path=/ and Max-Age=86400.
Secure follows the existing session-cookie setting (true in production, false locally).
Valid existing cookies are retained. This is an abuse-control identifier, not account authentication.

PNG/JPEG decoding, MIME consistency, byte and pixel limits are validated using the same validator as member uploads.
Defaults are 8 MiB and 16 million pixels. APNG and multiple files are rejected.
The endpoint is image-only; it accepts no prompt, engine selection, result limit or previous context.
The server chooses the registered default engine and FREE tier with fixed_window/l2, topK=20,
EXACT_TIMEFRAME, ANY_SYMBOL, ANY_ASSET_CLASS and ANY instrument/product scope.
Reranking defaults and result conversion reuse the member search contract.

### Final response

```json
{
  "requestId": "guest-<UUID>",
  "status": "NOT_FOUND",
  "inputPattern": null,
  "resultSet": {
    "status": "not_found",
    "resultCount": 0,
    "chartPreviewLimit": 4,
    "results": []
  },
  "errorCode": null,
  "missingFields": [],
  "warnings": []
}
```

- `SUCCEEDED`: results exist. inputPattern and resultSet reuse the existing display contracts.
- `NOT_FOUND`: search completed without matches; the actual response may include the analyzed inputPattern.
- `NEEDS_INPUT`: the current image cannot complete the search. Image replacement returns
  `IMAGE_REPLACEMENT_REQUIRED`, missingFields `["image"]` and null inputPattern.
  Missing metadata returns `SEARCH_NEEDS_INPUT` with normalized missingFields.
  Submit a clearer image as a new search; no server-side continuation is retained.

Warnings contain code objects, never engine diagnostic messages. requestId is an opaque correlation string,
not a member numeric request ID or a durable result lookup key. searchContext and effective-option hashes stay internal.

### Errors

Errors use the existing `{code, message, details}` envelope; localize by code.

| HTTP | code | Meaning |
|---|---|---|
| 400 | GUEST_SEARCH_SESSION_REQUIRED | Initialize cookies before the user submits again |
| 400 | GUEST_SEARCH_INVALID_CLIENT_ADDRESS | Invalid address on a trusted proxy path |
| 400 | CHAT_INVALID_REQUEST / INVALID_REQUEST | Invalid file or multipart input |
| 413 | INVALID_REQUEST or server default error | Proxy/servlet upload limit exceeded |
| 422 | INVALID_REQUEST / IMAGE_ANALYSIS_FAILED / PATTERN_EXTRACTION_FAILED | Engine could not process the input |
| 429 | GUEST_SEARCH_RATE_LIMIT_EXCEEDED | Cookie or IP rolling-hour quota exceeded |
| 429 | GUEST_SEARCH_ALREADY_RUNNING | One search is already running for this guest |
| 503 | SEARCH_CAPACITY_EXCEEDED | Global guest execution capacity is full |
| 503 | GUEST_SEARCH_LIMITER_UNAVAILABLE | Admission Redis is unavailable |
| 503 | SEARCH_ENGINE_UNAVAILABLE / UNKNOWN_SEARCH_ERROR | Engine or response-contract failure |
| 504 | SEARCH_ENGINE_TIMEOUT | Remaining search budget or engine read timeout expired |

Quota, concurrency and capacity errors include Retry-After and details.retryAfterSeconds.
Quota errors also expose windowSeconds, cookieMaxRequests and ipMaxRequests.
Do not automatically repeat the search POST. Missing CSRF is rejected with 403 by the security filter.

## Execution and retention

Spring invokes input-pattern then results while retaining intermediate context only in request memory.
Existing multipart serialization, error translation and per-stage idempotency keys are shared; guest calls do not retry automatically.
Original validated image bytes are sent to the engine. No display variants or attachment records are created.
Servlet multipart temporary files follow request cleanup.

Spring does not cache guest results, images or intermediate context in Redis.
The Python engine's existing idempotency response cache is separate and unchanged.
Historical market data and the engine registry are still read from the existing database.

The default shared waiting budget is 120 seconds. Each engine call uses the remaining budget for connect/read timeouts.
The request occupies a servlet thread, with no guest queue and a default global guest concurrency cap of two.
Closing the page does not guarantee Python computation cancellation; work may continue until completion or timeout.
There is no job recovery after a restart.

## Rate limits

Cookie and IP independently allow ten accepted requests within the preceding 3600 seconds.
People sharing an IP share its quota. Normalize IPs and use their SHA-256 digest in Redis keys.

One Lua script atomically checks both quotas and reserves a cookie execution lease plus a global execution slot.
Rate keys contain only request IDs and admission timestamps, expire 3600 seconds after the last admission,
and remove obsolete entries at the next check. Rejections do not extend quota TTL or add entries.
Execution leases are released on completion and expire after the waiting budget plus 30 seconds (150 by default).

Success, no matches, NEEDS_INPUT and engine input/image-analysis failures consume one request.
Pre-engine image validation failures, capacity rejections, engine outages, timeouts and invalid engine contracts refund reservations.
Redis failure during cleanup can delay release/refund until expiry. Admission fails closed with 503 if Redis is unavailable.

## Deployment

| Environment variable | Default |
|---|---|
| GUEST_SEARCH_COOKIE_MAX_REQUESTS | 10 |
| GUEST_SEARCH_IP_MAX_REQUESTS | 10 |
| GUEST_SEARCH_WINDOW_SECONDS | 3600 |
| GUEST_SEARCH_MAX_CONCURRENT | 2 |
| GUEST_SEARCH_TIMEOUT_SECONDS | 120 |
| GUEST_SEARCH_TRUSTED_PROXIES | empty |

Before deployment, configure GUEST_SEARCH_TRUSTED_PROXIES with the actual immediate Nginx/proxy addresses or narrow CIDRs.
Trust is evaluated using the original network peer, before framework forwarded-header wrappers.
Only trusted peers may supply X-Forwarded-For; walk right to left until the first untrusted address.
An empty setting ignores forwarded headers and may make all visitors behind a proxy share that proxy's IP quota.
Do not expose the API port with an arrangement that lets clients impersonate trusted proxy headers.

Configure the proxy response timeout and frontend request timeout above the search budget.
For the default 120-second budget, use at least 150 seconds as an initial setting and verify actual delays.
The frontend's existing common 15-second timeout is unsuitable for this endpoint.
