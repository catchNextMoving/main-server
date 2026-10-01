# Shared Binance request-weight limiting

API and batch use `weasel-core`'s Redis Lua coordinator for journal USD-M account/archive/history requests, Wallet permission/deposit/withdrawal requests, and batch futures/spot exchangeInfo. CDN/public data files and frontend DB-status polling are not charged. Unregistered REST routes fail closed. Separate unmerged spot-journal collection must register and integrate its routes.

All processes sharing an outbound public IP must use the same Redis/database, `BINANCE_RATE_LIMIT_EGRESS_GROUP`, budgets, and lease. IPs are not discovered automatically. Blue/Green must share the group; unrelated IPs use different groups. Redis Cluster keys share the group hash tag.

Before HTTP dispatch, an atomic script reserves the documented endpoint cost using Redis time. The default futures budget is 2,160 per rolling 60 seconds (10% below 2,400); spot uses 5,400. Response headers reconcile the conservative upper bound, including other in-flight requests and reservations after each observation. Late/lower readings cannot lower an active higher observation. This can overcount and trades throughput for safety. Completed requests/observations persist for 60 seconds after receipt; unknown responses retain their charge for up to 120 seconds by default. Only definitely unsent local requests are cancellable. API HTTP timeout must be shorter than the lease.

429/418 set a shared cooldown, respecting numeric or HTTP-date `Retry-After`. Missing/invalid values default to 60 seconds for 429 and three days for 418. In-flight HTTP requests are not cancelled. Redis failure or differing instance policies blocks new dispatch; there is no private-counter fallback.

Futures costs: archive generation 1,000, archive polling 10, account/balance/userTrades/allOrders 5, income 30, exchangeInfo 1. Spot exchangeInfo costs 20. SAPI IP budgets are endpoint-specific: permissions/deposits cost 1 and use 10,800/rolling minute. Withdrawal history costs UID weight 18,000; conservatively combine ALL accounts into one 162,000/rolling-minute bucket (at most nine requests per group/minute), rather than incorrectly identifying UID from an API key. SAPI headers never enter the futures bucket. See [official Wallet rules](https://developers.binance.com/en/docs/products/wallet/general-info) and [futures account weights](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/account).

Monthly archive quota remains separate. Pre-dispatch IP refusal creates no monthly reservation. An explicit HTTP 429/418 refunds only that rejected local archive reservation. A sent archive with unknown outcome stays `REQUEST_UNCERTAIN`, retaining monthly usage and preventing blind resubmission.

Requests register the job, collection reference time, and all windows in one DB transaction. Each API instance has one worker and no in-memory backlog. The default one-second dispatcher claims one eligible `QUEUED`, due `WAITING_RATE_LIMIT/WAITING_QUOTA`, or expired `RUNNING` job. Connection/job `FOR UPDATE SKIP LOCKED` and the active-connection unique index prevent duplicate execution. Budget/cooldown/coordinator waits preserve `WAITING_RATE_LIMIT` and release the worker; ordinary worker capacity waits remain `QUEUED`.

Successful history pages use temporary DB checkpoints with parser fields only, without credentials, signed URLs, Wallet addresses or tags. Imported windows and existing download IDs are reused. Permissions and archive creation/status are never cached. Completion, monthly-quota pause, or disconnect clears checkpoints; failed jobs retain them for retry. Terminal/quota checkpoints older than seven days are cleaned hourly.

Ownership, an execution token, lease expiry, and a fixed collection reference time are persisted. The default lease is 120 seconds. Every external request checks/renews ownership. Data/checkpoint writes and episode rebuilds validate the live token while holding the job row lock in the same transaction. Long DB mutations renew again before unlocking. A stale worker cannot overwrite a recovered execution.

Spring context close marks the instance draining and stops new claims. An in-flight HTTP response and its checkpoint can still be saved; the next request stops execution. Normal return makes the same job immediately available, while a forced exit recovers after lease expiry. New connection/sync admission during drain returns `503 TRADING_SYNC_WORKER_DRAINING`. Proxy traffic switching alone is not a drain signal; before termination, both colors can execute safely using shared DB ownership and Redis budgets. Infrastructure failures return work with a ten-second delay so other queued jobs can proceed.

An unfinished archive keeps its download ID and persistent poll count, then returns to `QUEUED` with a future `available_at`. Default polling is ten seconds, with at most 60 checks across automatic resumes; an explicit failed-job retry resets the check count. External reads can repeat after a crash before persistence; deduplication/checkpoints make ingestion safe, not exactly-once. Archive requests with an unknown outcome (`REQUESTING/REQUEST_UNCERTAIN`) are never blindly recreated.

Monthly archive quota is separate from IP weight. The foreground run ends as `PARTIALLY_COMPLETED`; unfinished windows become a separate `BACKFILL/WAITING_QUOTA` job. The shared worker claims it after `archive_retry_at` only when that connection has no active recent job. `POST /sync` continues to refresh recent history. See [frontend API](frontend-api.md).

The first V51 deployment requires stopping legacy workers when legacy journal jobs remain. They do not check execution ownership, so block sync admission and stop all legacy workers before migration. With no users or existing jobs and no sync activity while both versions are live, the normal Blue/Green procedure is safe; stopping old instances first is unnecessary. Check test jobs as well as user activity.

V51 requeues legacy RUNNING jobs, preserving windows/download IDs/quota usage/checkpoints. Missing legacy reference times fall back to the request end time. Missing legacy windows are rebuilt from the persisted request range. When legacy jobs remain, stop legacy workers before automatic Flyway at Green startup to avoid duplicate execution. Later versions with the same job contract can hand off through Blue/Green; future state/schema changes still need compatibility review.

Configuration:

- `BINANCE_RATE_LIMIT_EGRESS_GROUP=default`
- `BINANCE_FUTURES_WEIGHT_BUDGET=2160` (1,000–2,400)
- `BINANCE_SPOT_WEIGHT_BUDGET=5400` (20–6,000)
- `BINANCE_REQUEST_WEIGHT_LEASE=60s` (30 seconds–5 minutes, greater than HTTP timeout)
- `TRADING_JOURNAL_WORKER_POLL_INTERVAL=1000` (DB dispatch interval, milliseconds)
- `TRADING_JOURNAL_EXECUTION_LEASE=120s` (greater than HTTP timeout plus five seconds)
- `TRADING_JOURNAL_SHUTDOWN_AWAIT_SECONDS=25` (executor shutdown wait; provide matching process grace)
- `TRADING_JOURNAL_ARCHIVE_POLL_INTERVAL=10s`, `TRADING_JOURNAL_ARCHIVE_POLL_ATTEMPTS=60` (persistent archive checks)
- Existing `REDIS_HOST/PORT/PASSWORD/DATABASE`, SSL, and timeout settings, now also required by batch.

Spring Flyway applies pending migrations through V51 when the new API starts; follow the first-rollout conditions above and verify migration success and readiness before switching traffic. The current central Blue/Green deployment has no separate general migration stage. See the [central deployment contract](../../ko/deploy/CENTRAL_DEPLOYMENT_ko.md#매매일지-binance-제한기-배포) for environment injection and rollout requirements. Keep Redis AOF/noeviction and preserve group namespace/state/cooldown. Counter loss or group changes require operator verification of recent requests and any outstanding ban before resuming. Logs contain path/scope/status/cost/header observation/conservative bound/retryAt, never signed URLs, credentials, or payloads.

The limiter cannot guarantee zero 429s: unmanaged same-IP traffic is only visible after a response; additional interval limits, WAF, and Binance policy changes remain external constraints. Operators must verify current exchangeInfo rateLimits; they are not auto-refreshed. Every same-IP caller must participate in this gate for complete coordinated prevention. Rolling windows, pending reservations, and the combined withdrawal bucket intentionally limit throughput more than Binance itself.
