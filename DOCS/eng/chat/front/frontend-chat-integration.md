# Frontend Chat Integration

## Model
```text
chat_thread      -> one workspace conversation
chat_message     -> one timeline item
chat_attachment  -> uploaded image
USER             -> user message
ASSISTANT        -> backend/search response message
```

Image search results are rendered from the `ASSISTANT` message in the same thread.

## Send First Message
```text
POST /api/v1/chat/threads
Content-Type: multipart/form-data
```

Fields:

```text
title       optional string
content     optional string
contentJson optional application/json part for search settings
images      required file[] when submitting a search request
```

## Send Message To Existing Thread
```text
POST /api/v1/chat/threads/{threadId}/messages
Content-Type: multipart/form-data
```

Fields:

```text
content     optional string
contentJson optional application/json part for search settings
images      required file[] when submitting a search request
```

Search requests require at least one image. `content` is optional.
The response is a `ChatMessageResponse`. For `USER` messages it includes `userTurnIndex`, the 1-based request number inside the thread.

## Search contentJson
```json
{
  "resultLimit": 20,
  "resultOffset": 0,
  "searchPreferences": {
    "searchProfile": "fixed_window",
    "timeframeMode": "ANY_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY",
    "productFormScope": "ANY"
  }
}
```

Allowed values:

```text
resultLimit: 10 | 20 | 30
resultOffset: 0 or greater
searchProfile: fixed_window
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
productFormScope: SAME_PRODUCT_FORM | ANY
```

Do not send `resultLimit: null`. Use `20` as the default.
If `searchProfile` is omitted, Spring defaults it to `fixed_window`.
The current Spring API accepts only `fixed_window`; unsupported profiles are rejected before a search job is created.
Spring stores these preferences on the search request and forwards the effective scope fields to the search engine under `search_options.filters`:

```text
timeframeMode -> timeframe_mode
symbolMode -> symbol_mode
assetScope -> asset_scope
instrumentTypeScope -> instrument_type_scope
productFormScope -> product_form_scope
```

The ordinary spot/derivative preference maps to `productFormScope`. Use `instrumentTypeScope` only for exact instrument-type matching.

The search engine must treat these fields as candidate restrictions. For example, `symbolMode: SAME_SYMBOL_ONLY` means the engine should search only the query symbol after it has identified the query chart symbol.

## Load Threads
```text
GET /api/v1/chat/threads?limit=20
```

Render the returned order as-is.

## Update a Thread Title
```text
PATCH /api/v1/chat/threads/{threadId}
Content-Type: application/json
```

Request:

```json
{
  "title": "New analysis title"
}
```

The title is required and must contain 1 to 120 characters after whitespace normalization. The
success response is the updated `ChatThreadResponse`; update both the active thread and the sidebar
entry from its `id`, `title`, and `updatedAt` fields.

A blank or overlong title returns `400 CHAT_INVALID_REQUEST`. A thread that is not owned by the
current user or has been deleted returns `404 CHAT_THREAD_NOT_FOUND`.

## Delete Thread
```text
DELETE /api/v1/chat/threads/{threadId}
```

Response:

```text
204 No Content
```

Deletion is soft delete. The thread is removed from the user's sidebar and cannot be loaded through normal chat APIs.
In the same transaction, the backend moves the thread's `PENDING` and `RUNNING` search requests to `CANCELLED`.
Queued jobs do not start, and running jobs stop before the next search-engine stage or result persistence after the
current response arrives. An already-running search-engine HTTP call may not stop immediately, but a late response
cannot overwrite the cancelled state.

The backend removes the thread's `display` and `preview` attachment files after the delete transaction commits.
It also removes `analysis` files for cancelled `PENDING` searches after commit; a `RUNNING` search removes its
`analysis` file through the job cleanup path. File deletion failures are written only to server `WARN` logs and do
not change the `204 No Content` response.

## Limits
```text
max active threads per user: 40
max processes per thread: 40
```

A process means one `USER` message. `ASSISTANT` messages are not counted.

If the user tries to create the 41st active thread:

```text
HTTP 409 Conflict
```

```json
{
  "code": "CHAT_THREAD_LIMIT_EXCEEDED",
  "message": "Chat thread limit exceeded.",
  "details": {
    "maxThreads": 40
  }
}
```

If the user tries to send the 41st process in one thread:

```text
HTTP 409 Conflict
```

```json
{
  "code": "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED",
  "message": "Chat thread process limit exceeded.",
  "details": {
    "maxProcessesPerThread": 40
  }
}
```

Requests that start a search have an additional concurrency limit.

```text
maximum active searches in the same thread: 1
maximum active searches for one user across different threads: 2
active statuses: PENDING, RUNNING
statuses that do not occupy a slot: NEEDS_INPUT, SUCCEEDED, FAILED, CANCELLED
```

If the same thread already has an active search, the API returns `HTTP 409 Conflict` with
`CHAT_THREAD_SEARCH_ALREADY_RUNNING`. If the user already has searches in two different threads,
a search in a third thread returns `HTTP 409 Conflict` with
`ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED`. Rejected requests are not queued, and messages or a new
thread created by the rejected request are not persisted.

The backend does not create or delete sessions automatically. The frontend should show a toast/alert and let the user create or delete sessions manually.

## USER Account Search Rate Limit

Accounts whose database role is `USER` can start up to 20 new searches in the preceding 60 minutes,
regardless of subscription product. `ADMIN` is exempt from this quota but keeps the concurrency limits above.
The window rolls with each request; records exactly 60 minutes old are excluded.

Both image-bearing thread creation and message submission share the same quota. A persisted search request
counts in every state, including `NEEDS_INPUT`, failure, cancellation and success, even if its thread is deleted.
Text-only messages, result/status reads, SSE connections and internal retries of the same search do not consume
additional requests. Rejected submissions and rolled-back transactions do not consume quota.

Once the quota is exhausted, provided no concurrency limit rejects the request first:

```http
HTTP/1.1 429 Too Many Requests
Retry-After: 120
```

```json
{
  "code": "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED",
  "message": "Search request limit exceeded. Please try again later.",
  "details": {
    "maxRequests": 20,
    "windowSeconds": 3600,
    "retryAfterSeconds": 120
  }
}
```

`retryAfterSeconds` is the rounded-up number of seconds until the next slot becomes available.
Use it for localized Korean/English feedback without automatically resubmitting the search.
It describes availability at response time; another tab can consume the slot before the next request.
A rejected submission does not persist its new thread, messages or attachment rows, and does not launch a job.

Admission holds the account's database lock through search-request persistence and reads shared search history
using the existing `(user_id, created_at desc, id desc)` index. Deployment/restart does not reset usage.
Configure `CHART_SEARCH_USER_MAX_REQUESTS` (default 20) and
`CHART_SEARCH_RATE_LIMIT_WINDOW_SECONDS` (default 3600) with positive values, identical on Blue and Green.
After a limit reduction or ADMIN-to-USER role change, enough recent records must expire to satisfy the current limit.

## Load Messages
```text
GET /api/v1/chat/threads/{threadId}/messages?limit=50
```

Messages are returned in ascending order. Use `attachments[].contentUrl` for images and display the
user-provided original image filename from `attachments[].originalFilename`.
`messages[].userTurnIndex` is the 1-based index of the `USER` message within the thread. It is `null` for `ASSISTANT` messages.

Example:

```json
{
  "id": 101,
  "threadId": 10,
  "role": "USER",
  "userTurnIndex": 18,
  "content": "Find similar sections.",
  "contentJson": {},
  "attachments": [
    {
      "id": 201,
      "type": "IMAGE",
      "storageProvider": "LOCAL",
      "storageKey": "chat-attachments/2026/08/1/example/display.jpg",
      "originalFilename": "bitcoin chart 2026.png",
      "mimeType": "image/jpeg",
      "fileSizeBytes": 182340,
      "width": 1080,
      "height": 1920,
      "sha256": "example-sha256",
      "metadataJson": {},
      "contentUrl": "/api/v1/chat/attachments/201/content",
      "createdAt": 1770000000
    }
  ],
  "createdAt": 1770000000
}
```

## Subscribe To Search Events
```text
GET /api/v1/chart-search/stream?threadId={threadId}
Accept: text/event-stream
```

The session cookie is required in both local and production environments. When the local frontend
uses a different origin, connect with `new EventSource(url, { withCredentials: true })`. SSE uses a
safe GET request and does not require a CSRF header.

Initial event order:

```text
connected
snapshot
```

`connected` includes the server-recommended reconnect delay in the SSE `retry` field. `snapshot`
restores durable database state that may have changed while the client was disconnected. It contains
up to the latest 50 search requests in descending creation order.

```json
{
  "threadId": 10,
  "serverTime": 1770000012,
  "requests": [
    {
      "requestId": 100,
      "threadId": 10,
      "userMessageId": 101,
      "assistantMessageId": 102,
      "status": "RUNNING",
      "stage": "SEARCHING",
      "searchMode": "IMAGE_ONLY",
      "assistantContentJson": {},
      "errorCode": null,
      "errorMessage": null,
      "createdAt": 1770000000,
      "completedAt": null
    }
  ]
}
```

Search progress event name:

```text
chart-search
```

Event data:

```json
{
  "requestId": 100,
  "threadId": 10,
  "userMessageId": 101,
  "assistantMessageId": 102,
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "assistantContentJson": {},
  "completedAt": 1770000012
}
```

Use SSE as the main update path. Update the matching assistant message by `assistantMessageId`. The
server writes an SSE comment heartbeat every 15 seconds; it is not delivered as a JavaScript event.
During deployment shutdown the server emits `server-restarting` and completes the connection. Keep
the browser's `EventSource` automatic reconnect behavior enabled so it connects to the new instance.

Redis Pub/Sub events are transient notifications and are not replayed. `Last-Event-ID` replay is not
supported. After reconnect, apply `snapshot` as the durable database state. Events can be duplicated,
so merge them idempotently by `requestId`.

## SSE Connection Limit

Both `USER` and `ADMIN` accounts can hold four valid SSE subscriptions across all API instances.
This is separate from the two-concurrent-search limit. Tabs viewing completed conversations also hold a
subscription. Keep closing the previous source when changing conversations or leaving the workspace.

The `sse:<UUID>` event ID is an opaque subscription identifier, preserved on every state event.
Read request IDs and statuses from the JSON payload. Native `EventSource` sends `Last-Event-ID`
on automatic reconnect, allowing the same subscription to transfer to another instance even at capacity.
Do not close and recreate the source merely because of a transient disconnect or `server-restarting`.
Replay remains unsupported; use the new DB snapshot to restore state.
A new object, initial connection or page reload is a new subscription.

A fifth new subscription receives:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/json
Retry-After: 45
```

```json
{
  "code": "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED",
  "message": "Too many live search connections. Close another tab and try again.",
  "details": {
    "maxConnections": 4,
    "retryAfterSeconds": 45
  }
}
```

The delay reflects the earliest current lease expiry; active subscriptions can renew beyond that time.
Closing another tab frees its slot when disconnect is detected. Completion, timeout and error release
ownership; after abrupt API termination, orphaned ownership expires 60 seconds after the last renewal.
A send or close failure on one stale emitter removes that local connection, records its duration, and
releases its ownership without interrupting delivery of the same Redis event to other subscriptions.

Redis failure returns `503 SSE_CONNECTION_REGISTRY_UNAVAILABLE`. Shutdown or loss of ownership during
initialization returns `503 SSE_CONNECTION_UNAVAILABLE`. Both include `Retry-After` and
`details.retryAfterSeconds`. A connection that cannot renew Redis ownership is closed.

Native `EventSource.onerror` does not expose the HTTP status or JSON response. Preserve automatic
reconnection after an established stream disconnects. HTTP errors such as 429/503 can leave the source
`CLOSED`, in which case automatic retry is not guaranteed. Keep the existing three-second polling fallback
for in-progress searches; reopening the conversation/workspace creates a new subscription.
Any future explicit SSE retry UI should wait before creating a new source and avoid immediate retry loops.
Do not treat a stream error as a failed search or resubmit the search itself.

## Poll Search Status
```text
GET /api/v1/chart-search/requests/{requestId}
```

Use polling if SSE reconnect fails, after reload, or to verify the final state of a specific request.

## Assistant States
Running:

```json
{
  "status": "RUNNING",
  "stage": "ANALYZING_IMAGE",
  "message": "Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": null,
  "resultSet": null
}
```

Input pattern ready:

```json
{
  "status": "RUNNING",
  "stage": "INPUT_PATTERN_READY",
  "message": "Input chart pattern is ready. Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null
}
```

Succeeded:

```json
{
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "message": "Found 20 similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": {
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "appliedOptions": {
      "filters": {
        "timeframeMode": "EXACT_TIMEFRAME",
        "symbolMode": "SAME_SYMBOL_ONLY",
        "assetScope": "SAME_ASSET_CLASS",
        "instrumentTypeScope": "SAME_INSTRUMENT_TYPE",
        "productFormScope": "SAME_PRODUCT_FORM"
      }
    },
    "results": [],
    "summary": {}
  }
}
```

Failed:

```json
{
  "status": "FAILED",
  "stage": "FAILED",
  "message": null,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_ENGINE_UNAVAILABLE"
}
```

For `FAILED`, translate the public `errorCode` in the frontend. Supported codes are `SEARCH_CAPACITY_EXCEEDED`, `SEARCH_ENGINE_UNAVAILABLE`, `SEARCH_ENGINE_TIMEOUT`, `IMAGE_ANALYSIS_FAILED`, `PATTERN_EXTRACTION_FAILED`, `INVALID_REQUEST`, and `UNKNOWN_SEARCH_ERROR`. Treat missing or unknown codes as `UNKNOWN_SEARCH_ERROR`; do not render backend diagnostic text. `SEARCH_CAPACITY_EXCEEDED` should ask the user to try again shortly without automatically resubmitting the search.

## Frontend Rules
```text
Disable send until image attachment is ready.
Disable duplicate send while request is in flight.
After POST success, reload messages or subscribe to updates.
Merge snapshot entries by requestId after the connected event.
Keep EventSource auto-reconnect enabled after server-restarting or network errors.
Treat the reconnect snapshot as the authoritative database state.
Apply duplicate chart-search events idempotently.
Render RUNNING as loading, but show the input pattern card first when contentJson.inputPattern exists.
Render SUCCEEDED from contentJson.inputPattern and contentJson.resultSet.
Render FAILED from the localized errorCode and keep inputPattern if present.
Ignore unknown stage values and render from status/inputPattern/resultSet.
```

## Current Backend Status
Implemented:

```text
USER message persistence
image attachment persistence
thread soft delete with active search cancellation
thread title update
thread/process limit enforcement
chart_search_request creation
ASSISTANT RUNNING message persistence
progressive search engine HTTP client job
polling status API
SSE stream API
ASSISTANT update to INPUT_PATTERN_READY/SUCCEEDED/FAILED
search engine response mapping to frontend resultSet
```

Not implemented yet:

```text
prompt-only search
natural-language load more
result-reference follow-ups
multi_scale search profile
```
