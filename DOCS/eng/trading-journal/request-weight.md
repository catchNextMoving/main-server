# Shared Binance request-weight limiting

API and batch use `weasel-core`'s Redis Lua coordinator for journal USD-M account/archive/history requests, Wallet permission/deposit/withdrawal requests, and batch futures/spot exchangeInfo. CDN/public data files and frontend DB-status polling are not charged. Unregistered REST routes fail closed. Separate unmerged spot-journal collection must register and integrate its routes.

All processes sharing an outbound public IP must use the same Redis/database, `BINANCE_RATE_LIMIT_EGRESS_GROUP`, budgets, and lease. IPs are not discovered automatically. Blue/Green must share the group; unrelated IPs use different groups. Redis Cluster keys share the group hash tag.

Before HTTP dispatch, an atomic script reserves the documented endpoint cost using Redis time. The default futures budget is 2,160 per rolling 60 seconds (10% below 2,400); spot uses 5,400. Response headers reconcile the conservative upper bound, including other in-flight requests and reservations after each observation. Late/lower readings cannot lower an active higher observation. This can overcount and trades throughput for safety. Completed requests/observations persist for 60 seconds after receipt; unknown responses retain their charge for up to 120 seconds by default. Only definitely unsent local requests are cancellable. API HTTP timeout must be shorter than the lease.

429/418 set a shared cooldown, respecting numeric or HTTP-date `Retry-After`. Missing/invalid values default to 60 seconds for 429 and three days for 418. In-flight HTTP requests are not cancelled. Redis failure or differing instance policies blocks new dispatch; there is no private-counter fallback.

Futures costs: archive generation 1,000, archive polling 10, account/balance/userTrades/allOrders 5, income 30, exchangeInfo 1. Spot exchangeInfo costs 20. SAPI IP budgets are endpoint-specific: permissions/deposits cost 1 and use 10,800/rolling minute. Withdrawal history costs UID weight 18,000; conservatively combine ALL accounts into one 162,000/rolling-minute bucket (at most nine requests per group/minute), rather than incorrectly identifying UID from an API key. SAPI headers never enter the futures bucket. See [official Wallet rules](https://developers.binance.com/en/docs/products/wallet/general-info) and [futures account weights](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/account).

Monthly archive quota remains separate. Pre-dispatch IP refusal creates no monthly reservation. An explicit HTTP 429/418 refunds only that rejected local archive reservation. A sent archive with unknown outcome stays `REQUEST_UNCERTAIN`, retaining monthly usage and preventing blind resubmission.

During sync, budget/cooldown/coordinator waits persist `WAITING_RATE_LIMIT`, `retryAt`, and the stable collection reference time in PostgreSQL, releasing the worker. A five-second scheduler resubmits due jobs into the existing executor. Conditional DB claim happens only at worker execution, preventing duplicate claims across instances and preserving waiting jobs if a JVM dies while queued. Executor rejection preserves a waiting job. The active-connection unique index includes waiting jobs. Already-imported windows and existing download IDs are reused.

Successful history pages use temporary DB checkpoints to avoid repeating the first page whenever a large query is paused. Store only parser fields; no credentials/signed URLs/Wallet addresses or tags. Permissions and archive creation/status are never cached. Completion, monthly-quota pause, or disconnect clears checkpoints. Failed-job checkpoints remain for retry; terminal/quota records older than seven days are cleaned hourly. General QUEUED/RUNNING crash recovery is not added: a process crash after execution claim can still leave an orphan RUNNING job. Frontend state/status changes are documented in [frontend API](frontend-api.md).

Monthly archive quota is separate from IP weight. The current run terminates as `PARTIALLY_COMPLETED`; unfinished windows move to a separate `BACKFILL/WAITING_QUOTA` job. Due `archive_retry_at` tasks are submitted every minute to the existing executor. `POST /sync` updates recent history without resuming monthly waits. Background history requests use the same shared IP limiter and `WAITING_RATE_LIMIT` handling. Deployment requires migration `V50` and the matching frontend contract, but no new environment variables. Apply the migration when no sync is running, without mixed old/new API instances.

Configuration:

- `BINANCE_RATE_LIMIT_EGRESS_GROUP=default`
- `BINANCE_FUTURES_WEIGHT_BUDGET=2160` (1,000–2,400)
- `BINANCE_SPOT_WEIGHT_BUDGET=5400` (20–6,000)
- `BINANCE_REQUEST_WEIGHT_LEASE=60s` (30 seconds–5 minutes, greater than HTTP timeout)
- `TRADING_JOURNAL_RATE_LIMIT_RESUME_INTERVAL=5000` (API, milliseconds)
- Existing `REDIS_HOST/PORT/PASSWORD/DATABASE`, SSL, and timeout settings, now also required by batch.

Apply Flyway V49 before starting the new code. Keep Redis AOF/noeviction and preserve group namespace/state/cooldown. Counter loss or group changes require operator verification of recent requests and any outstanding ban before resuming. Logs contain path/scope/status/cost/header observation/conservative bound/retryAt, never signed URLs, credentials, or payloads.

The limiter cannot guarantee zero 429s: unmanaged same-IP traffic is only visible after a response; additional interval limits, WAF, and Binance policy changes remain external constraints. Operators must verify current exchangeInfo rateLimits; they are not auto-refreshed. Every same-IP caller must participate in this gate for complete coordinated prevention. Rolling windows, pending reservations, and the combined withdrawal bucket intentionally limit throughput more than Binance itself.
