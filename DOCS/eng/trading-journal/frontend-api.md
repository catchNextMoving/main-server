# Binance USD-M Trading Journal Frontend API Contract

All endpoints are under `/api/v1/trading-journal` and use the authenticated session and SPA CSRF contract. The MVP supports Binance USDⓈ-M Futures only. API keys and secrets are never returned or logged and are stored only as AES-256-GCM ciphertext. `TRADING_JOURNAL_ENCRYPTION_KEY` must be a base64-encoded 32-byte value; missing keys and decryption failures fail closed.

Users must create a Binance key with trading and withdrawal disabled. The server validates both the USD-M account and Wallet `apiRestrictions.enableReading=true`; trading and withdrawal permissions are not required. Users must still verify that those permission toggles remain disabled in the Binance console.

The current model allows at most one `BINANCE + USD_M_FUTURES` connection per user. Reconnecting replaces that user's stored credentials. The Binance USDⓈ-M balance `accountAlias` identifies the account, so another CatchNext account cannot connect it even with a different API key. Neither this identity nor the existing owner's details are returned. Connections, sync status, episode lists/details/notes, and ledger entries are all scoped through the authenticated `userAccountId`; one user cannot read or mutate another user's resources by supplying their IDs.

## Endpoints

Connection responses and every `Sync` response (start, historical retry and polling) include numeric `storedFills` and `storedFinancialEvents`: all currently retained fills, and the combined count of futures income ledger events plus actual Wallet deposits/withdrawals for that connection. Counts ignore date, symbol, hidden and important filters, return zero when empty, include data retained after disconnect, and reflect deduplication, retention and deletion. Even a completed historical job returns current storage counts. These are separate from per-job `imported*` counts; `limits.maxFills` and `limits.maxLedgerEvents` remain unchanged.

`GET /summary` additionally returns `tradeStatistics: { total, longTrades, shortTrades }`. Each group contains numeric `tradeCount`, `winningTradeCount`, `losingTradeCount`, `breakevenTradeCount`, `incompleteFinancialTradeCount` and `winRate`. Win rate is wins divided by all closed trades, including break-even trades, multiplied by 100 and rounded half-up to two decimal places. It is a 0–100 number, or `null` with no trades.

Count one `CLOSED` position whose final `closed_at` is in `[from,to)`, excluding open positions and including hidden/important positions and positions opened before the range. Statistics ignore list symbol/direction/outcome filters. Use actual `direction` for long/short groups, including one-way `BOTH` positions; classify wins/losses/break-even by `netPnl` after commission and funding. `incompleteFinancialTradeCount` counts positions with unconverted fees in other assets. Total equals long plus short; trades equal wins plus losses plus break-even. Existing optional dates, epoch milliseconds and retention-window rules remain unchanged.

V53 backfills storage counts and UTC daily statistics and maintains them in the source transaction. Statistics combine complete UTC-day aggregates with raw records for partial boundary days; summary reads share one consistent snapshot. Existing financial totals and cumulative-series queries continue reading the original sources.

- `POST /connection`, `GET /connection`, `DELETE /connection`. A different CatchNext account already holding this Binance account causes `409 TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED` with empty `details`. If an existing connection cannot be identified, registration fails closed with `503 TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE`.
- `POST /sync`, `GET /sync/{syncId}`
- `GET /episodes?page={1..}&size={1..100}&from=&to=&symbol=&positionSide=&outcome=&important=&visibility=&includePreview=`
- `GET /episodes/calendar?year=&groupTimeZone=&symbol=&positionSide=&outcome=&important=&visibility=`
- `GET /episodes/hidden-counts?from=&to=&symbol=&positionSide=&outcome=&important=&groupTimeZone=`
- `GET /episodes/{episodeId}`
- `PATCH /episodes/{episodeId}`
- `PATCH /episodes/{episodeId}/memo`
- `GET /ledger?page={1..}&size={1..100}&from=&to=&eventType=`
- `GET /wallet-transactions?page={1..}&size={1..100}&from=&to=&direction=`
- `GET /summary` or `GET /summary?from={epochMs}&to={epochMs}`
- `GET /summary/symbols`

Connections require a read-only Binance key. The server checks `apiRestrictions` at connection, sync start, and repeatedly during import. Enabled trading, withdrawal, or transfer permissions cause `422 BINANCE_API_KEY_UNSAFE_PERMISSIONS` with `details.enabledPermissions` (Binance field names) on connection or sync start. Missing core permission fields fail closed with `BINANCE_API_KEY_PERMISSIONS_INVALID`. If permissions change while a sync runs, it stops at the next check and `GET /sync/{syncId}` reports `FAILED`, `errorCode=BINANCE_API_KEY_UNSAFE_PERMISSIONS`, and `enabledPermissions`. Imported data is retained; disable those permissions in Binance and retry the sync. Checks cannot atomically guard every Binance request against a simultaneous permission change.

Disconnecting destroys credential ciphertext and releases account ownership, but retains imported fills, ledger entries, episodes, and notes.

An initial sync fixes its upper bound at the current journal tier's retention cutoff. Trade and income data use archive windows of at most one year. Actual crypto deposits and withdrawals use separate 89-day Wallet API windows and paginate each window with `limit=1000` and `offset` until an empty page. An ambiguous archive request failure is not automatically retried because it can consume the monthly quota. A valid header-only CSV, including zipped CSV, is imported as an empty period: `IMPORTED` means the archive was read, not that trades existed. Empty files or missing required headers fail with `BINANCE_ARCHIVE_INVALID` instead of recording an imported window or a completed sync. Re-imports are idempotent through exchange identity keys.

Incremental syncs starting within the last 89 days read income through the paginated REST endpoint rather than consuming the monthly archive quota. Before rebuilding episodes, foreground syncs also reconcile recent fills; history-only jobs do not repeat this recent REST work. Reconciliation normally rechecks the last seven days; when an incremental sync spans a longer gap, it starts seven days before that gap, capped at the last 89 days. The symbol-less `allOrders` endpoint discovers symbols with executed orders, supplemented by symbols already stored locally; `userTrades` is then queried per symbol. A full 1,000-row response is split into smaller time ranges, and an unsplittable full range fails instead of silently accepting truncated history. Fills are deduplicated by connection, symbol, and exchange trade ID, so only missing fills are inserted. Incremental ranges older than 89 days retain the archive path; this reconciliation cannot recover fills outside Binance's recent REST-history limit. Even when `completedWindows=totalWindows`, sync `status` remains `RUNNING` until reconciliation and episode rebuilding finish.

If a fill's symbol is absent from `market_symbol`, the row is skipped and one warning per symbol records the connection ID, a log-safe symbol, and the number of skipped rows. The warning neither fails the sync nor automatically recovers those rows; operators must check symbol registration and whether the affected trade period needs re-importing. Credentials and fill identifiers are not logged.

Retrying a failed initial sync or backfill resumes the most recent failed job whose windows fully cover the current policy range instead of creating a replacement window set. Imported windows are skipped, polling windows reuse their stored `downloadId`, and only windows that remain `REQUESTED` create a new archive request. `REQUESTING` and `REQUEST_UNCERTAIN` windows are never automatically resubmitted because doing so could consume the monthly quota twice. Archive downloads allow HTTPS Binance hosts and the explicitly known Binance CloudFront distribution only. The CSV parser accepts both API-style camelCase headers and the human-readable headers, BOM, UTC date-time strings, and asset-suffixed amounts returned by live download archives.

Paid and administrator six-year backfills request only the range preceding existing coverage. All windows execute newest-range-first. Trade and income archives each allow at most one year per request and five requests per UTC month, with local reservations per connection and kind. A new six-year initial import therefore cannot finish in one month. At the local limit, episodes are rebuilt from contiguous imported history and the current job terminates as `PARTIALLY_COMPLETED`. Only unfinished windows are copied into a separate `BACKFILL/WAITING_QUOTA` job. Original progress, download IDs, attempts, and monthly usage are retained. Its retry time is the first day of the next UTC month. The DB worker claims due history jobs; a connection-row lock and active-job check prevent concurrent history/recent syncs and duplicate claims across API instances. Busy workers leave tasks waiting in the DB without a memory backlog, including across API restarts.

`POST /sync` updates recent data in a separate job instead of resuming waiting history. Recent incremental ranges within 89 days use REST; longer new gaps still require archives and monthly quota. History-only jobs import old windows and rebuild episodes without refreshing recent REST data. Failed history jobs are not retried forever; `POST /sync/history` explicitly retries them. Outside requests, including Binance web downloads, are not visible to the local usage counter. Late historical fills may change reconstructed episodes and PnL summaries. Migration `V50` also converts existing quota-waiting runs into partial results and separate history jobs without resetting source data or monthly usage.

The new list contract uses one-based `page` and `size`; `size` defaults to 10 and accepts 1 through 100. Omitting `from` and `to` queries the authenticated user's complete retained history. For one selected local calendar day, the frontend sends its start as inclusive epoch-millisecond `from` and the next day's start as exclusive `to`. They must be supplied together, satisfy `from < to`, and span no more than 26 hours to cover daylight-saving transitions. Changing the selected date starts a new `page=1` request.

Compact and detailed episode lists use the same endpoint, pagination, and filters. Omit `includePreview` (or send `false`) for compact rows; only detailed cards request `includePreview=true`. The compact row can show `symbol`, `marketType`, `direction` (`LONG`/`SHORT`), `status` and `outcome`, `openedAt → closedAt`, `averageEntryPrice → averageExitPrice`, `netPnl` with `pnlAsset`, `important`, and `hidden`. Use `direction` rather than the hedge-lane `positionSide=BOTH` for the long/short badge. For an open episode, `closedAt`, `averageExitPrice`, and `outcome` are null; a present `netPnl` is not a final result, so rendering a dash for exit and final PnL is a frontend rule. `entryNotional` remains available in both views as notional exposure, not cash committed, and compact requests perform no card-candle reads. Resetting date, filter, or page state when switching views is frontend state management.

Episode pages filter by initial-entry `openedAt`, sort by `(openedAt DESC, id DESC)`, and accept optional `symbol`, `positionSide`, `outcome`, and boolean `important`. `visibility` is `VISIBLE | HIDDEN | ALL` and defaults to `VISIBLE`, so existing calls exclude hidden episodes. Ledger pages filter by `occurredAt`, sort by `(occurredAt DESC, id DESC)`, and accept optional `eventType=FUNDING_FEE|FUTURES_WALLET_TRANSFER|OTHER`. Count and page-item queries use the same connection, date, and optional filters inside one read-only repeatable-read transaction. A later sync may change page composition on a later request.

Every current episode has `marketType=USD_M_FUTURES`; spot trades are not imported. Each episode includes `entryNotional = entryQuantity × averageEntryPrice`, the cumulative position notional exposure in the USD-M symbol's quote asset (normally `pnlAsset`). It is not actual margin/cash committed and is `null` when the average entry price is unavailable. `leverage` and `entryInitialMargin` mean the leverage and actual initial margin **at entry**. Historical imported fills do not include them, so both are `null` unless an exact value is known; never infer a historical value from current account leverage. The frontend must not render null values as a multiplier or invested amount. `includePreview=true` opts into candle work; the default and detail responses have `preview=null`. A closed episode's preview selects the finest stored-candle timeframe whose at-most-120 candles contain both first entry and final exit without missing candles between them: `5m → 1h → 4h → 1d → 1w`. It falls back when candles are missing and is `null` if none qualifies. An open episode uses the latest at-most-120 `5m` candles, with nullable `entryMarker` when entry is outside the window and `exitMarker=null`. `preview` contains `timeframe`, chronological `candles` (same candle fields and epoch-second times as detail charts), and nullable `entryMarker`/`exitMarker` (epoch-millisecond times and the actual first-entry/final-exit fill prices, which may differ from episode averages).

For deployment compatibility, requests without `page` retain the previous `from`/`to`/`limit`/`cursor` keyset mode. `important=true` may query before the plan cutoff so retained important history remains reachable, but each legacy request spans at most the current journal policy's retention years (three for free, six for paid/admin). Cursor signatures include both `important` and `visibility`, and a cursor cannot be reused after either filter changes. An unbounded numbered-page request with `important=true` intentionally searches all retained important history. Numbered page mode rejects `cursor` or `limit`; `size` requires `page`. A paired daily `from`/`to` is allowed with `page`.

`GET /summary` without dates queries the full current policy retention window, from the free account's three-year or paid/admin account's six-year cutoff through the request time. It includes only data retained and imported so far; it does not fetch missing historical data. Explicit dates must be supplied together, remain inclusive/exclusive with `from < to`, and span at most the current policy's retention years. Supplying only one date returns `TRADING_INVALID_REQUEST`. Summary trade PnL and commission use fill `executedAt`; funding and futures-wallet transfers use ledger-event `occurredAt`.

`GET /connection` includes `activeSyncId`, `lastSyncId` (latest user-requested run), nullable `historyBackfill={syncId,status,remainingWindows,retryAt}`, `journalTier`, and `limits`. Legacy `resumableSyncId` remains available for quota-waiting IDs, but new clients must not use it to restore the foreground run. `remainingWindows` counts collection windows, not years or trades. `GET /sync/{syncId}` includes `importedDeposits`, `importedWithdrawals`, `completedWindows`, `totalWindows`, and all `TRADE | INCOME | DEPOSIT | WITHDRAWAL` windows. Status is `QUEUED | RUNNING | WAITING_RATE_LIMIT | WAITING_QUOTA | PARTIALLY_COMPLETED | COMPLETED | FAILED`; type is `INITIAL | INCREMENTAL | BACKFILL`.

`WAITING_RATE_LIMIT` is an active, automatically resumed sync, not a failure. Poll the same `syncId`; `activeSyncId` includes it. `retryAt` is an eligibility time, not a completion deadline. `errorCode` identifies `BINANCE_RATE_LIMIT_WAIT`, `BINANCE_IP_BANNED`, `BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE`. Legacy `TRADING_SYNC_WORKER_BUSY` waits still resume; new capacity waits stay `QUEUED`. Do not start another sync while active. Connection/start admission may return HTTP `503` with `details.retryAt` before a job exists. These are not unsafe-key-permission errors. No queue size or position is exposed. See [shared request-weight limiting](request-weight.md).

`QUEUED` includes accepted work, archive preparation waits, and returned deployment work. Keep polling the same sync ID; persisted progress automatically resumes after deployment/crash recovery. Admission during shutdown returns `503 TRADING_SYNC_WORKER_DRAINING`; retry on the active server. It is not an API-key permission error.

`PARTIALLY_COMPLETED` terminates the current execution with `completedAt` and `retryAt` for remaining history. The retry month is based on the quota-denied request time, so rebuilding across a UTC month boundary does not postpone history for another month. Stop polling and reload connection, list, and summary data. Restore `activeSyncId` if present; otherwise restore `lastSyncId`. Show `historyBackfill.status=WAITING_QUOTA` as a separate scheduled-history notice, leaving the normal latest-sync button enabled. Convert the UTC retry time to the user's timezone. History in `QUEUED/RUNNING/WAITING_RATE_LIMIT` is actually active and must follow `activeSyncId`. `retryAt` is populated for partial results and monthly waits as well as IP waits; other statuses return null.

`POST /sync/history` returns `202` for an eligible history resume or a failed-history retry. Before the monthly deadline it returns `409 TRADING_HISTORY_NOT_DUE` with `details.retryAt`; no pending history returns `404 TRADING_HISTORY_NOT_PENDING`, and another active sync returns `409 TRADING_SYNC_ALREADY_RUNNING`. Normal monthly automatic resumption does not require this endpoint.

## Journal tier and retention

The journal entitlement is independent from search `AccountTier`. An `ADMIN` role or an active `PAID` journal entitlement receives the paid policy; every other user receives the free policy.

- `FREE`: three UTC calendar years, at most 50,000 fills, and 100,000 combined financial events.
- `PAID` and `ADMIN`: six UTC calendar years, at most 150,000 fills, and 300,000 combined financial events.
- The financial-event cap is the deterministic union of futures income-ledger events and Wallet deposit/withdrawal events.
- Retention runs after every sync and before episode reconstruction. A complete episode and both sides of a shared flip-fill component are retained or removed together.
- An `important=true` episode protects its complete shared-fill retention component from both age and fill-count pruning. Protected fills do not consume the ordinary fill cap.
- Only `FUNDING_FEE` ledger events whose symbol and active interval match an important episode are protected from age and financial-event caps. Deposits, withdrawals, wallet transfers, and unrelated ledger entries are not protected. This keeps the episode's `fundingFee`, `netPnl`, and `outcome` stable across reconstruction.
- Important episodes are unlimited for every tier. User and connection row locks serialize concurrent state transitions.
- `important` and `hidden` are independent and may both be true. Clearing `important` does not delete old data immediately; normal retention applies on the next sync.
- If backfill adds an older first fill and changes the canonical `openingFillId`, memo, important, and hidden state move from the overlapping episode with the same symbol, position lane, and direction to the new canonical row. Derived rows absent from reconstruction are removed; opposite flip directions and Hedge lanes are never merged for state transfer.

Administrators use `GET|PUT /api/v1/admin/trading-journal/users/{userId}/entitlement` to read or set `FREE | PAID`, `validFrom`, nullable `validUntil`, and `source`. With no configured entitlement, configured fields including `updatedByUserId` are `null`; `effectiveJournalTier` and `limits` are always returned. A `FREE` PUT explicitly resets a paid entitlement.

```json
{
  "items": [{
    "id": 4102,
    "symbol": "BTCUSDT",
    "marketType": "USD_M_FUTURES",
    "positionSide": "BOTH",
    "direction": "LONG",
    "status": "CLOSED",
    "averageEntryPrice": 60100.25,
    "entryNotional": 1803.0075,
    "leverage": null,
    "entryInitialMargin": null,
    "averageExitPrice": 60500.75,
    "fillCount": 4,
    "realizedPnl": 12.34,
    "commission": 0.42,
    "fundingFee": -0.08,
    "netPnl": 11.84,
    "pnlAsset": "USDT",
    "commissionByAsset": {"USDT": "0.42"},
    "financialsComplete": true,
    "fundingAllocationStatus": "ALLOCATED",
    "outcome": "PROFIT",
    "memo": "Breakout confirmed",
    "important": true,
    "hidden": false,
    "preview": null
  }],
  "page": 1,
  "size": 10,
  "totalItems": 23,
  "totalPages": 3,
  "hasPrevious": false,
  "hasNext": true
}
```

All numbered-page metadata is non-null. When `totalItems` is zero, `totalPages` is zero and an empty `page=1` response is valid. A page beyond `totalPages` safely returns empty `items`. The server runs only the count and the selected page's `LIMIT/OFFSET`; clients must not prefetch all data or ten pages.

`PATCH /episodes/{episodeId}` partially updates the independent flags. At least one field is required.

```json
{"important": true, "hidden": true}
```

```json
{
  "episodeId": 4102,
  "important": true,
  "hidden": true,
  "importantUsage": {"current": 17, "limit": null, "unlimited": true}
}
```

Every tier returns `limit=null` and `unlimited=true`. `{}` returns `400 TRADING_INVALID_REQUEST`; missing or foreign-owned episodes return `404 TRADING_EPISODE_NOT_FOUND`. A non-important episode before the current policy cutoff cannot be revived with `important=true` and also returns that 404, but a hidden-only update remains valid because it does not revive the episode as important. An already-important historical episode remains available through list, detail, memo, and chart APIs, may change hidden state, and may be released with `important=false`.

`GET /episodes/hidden-counts` returns date-group counts without expanding every paginated list response. It uses the same optional date, `symbol`, `positionSide`, `outcome`, and `important` filters, ignores list visibility, and always counts hidden episodes. `groupTimeZone` is an IANA zone ID, defaults to `Asia/Seoul`, and defines each `date` by converting episode `openedAt` into that local calendar date. A client grouping by UTC must explicitly send `groupTimeZone=UTC` and use the same zone for its group keys.

`GET /episodes/calendar?year=2026&groupTimeZone=Asia/Seoul` supports a year-wide contribution grid. Required `year` is 1970–9998; optional `symbol`, `positionSide`, `outcome`, `important`, and `visibility` match list filters, with default `visibility=VISIBLE`. The response contains every local date of the year in ascending order (365/366 `days`), each with `episodeCount` and `netPnlByAsset`; empty days have zero count and an empty map. Different PnL assets are never added together. Ordinary episodes before the policy cutoff and future days have null `fromEpochMs`/`toEpochMs`; `important=true` can include retained historical important episodes. The bounds are inclusive/exclusive and account for the IANA time zone, DST, current time, and policy cutoff.

```json
{
  "year": 2026,
  "groupTimeZone": "Asia/Seoul",
  "days": [
    {"date": "2026-07-10", "fromEpochMs": 1783609200000, "toEpochMs": 1783695600000,
      "episodeCount": 2, "netPnlByAsset": {"USDT": -0.82}}
  ]
}
```

For a selected day with non-null bounds, request `GET /episodes?page=1&size=10&from={day.fromEpochMs}&to={day.toEpochMs}` with the same filters; add `includePreview=true` only in detailed view. If the retention cutoff moves between calendar and list requests, the list clips a straddling day to the current cutoff; a fully expired day still produces the existing policy-range error. Clearing the day selection and omitting `from`/`to` when another region is chosen is frontend state management.

```json
{
  "groupTimeZone": "Asia/Seoul",
  "counts": [{"date": "2026-09-21", "count": 3}]
}
```

## Event chart policy

Clients that render only `actions[].charts` may request `GET /episodes/{episodeId}?includeEventCharts=false`. All original `events[].fill` data and presentation `actions[].charts` remain available, while each `events[].charts` is `{}` and the omitted raw chart queries are skipped. Omitting the parameter preserves the existing response with raw event charts.

- `INITIAL_ENTRY` and `FINAL_EXIT`: up to 240 candles for each of `5m`, `1h`, `4h`, `1d`, and `1w`.
- `SCALE_IN` and `PARTIAL_EXIT`: up to 240 `5m` candles.
- Candles are ascending and end with the candle containing the fill.
- Candle times follow the existing market API and use epoch seconds.
- The separate marker preserves the exact fill `executedAtEpochMs` and price.
- Rendering the marker dot and positioning it on the chart are frontend responsibilities.
- These rules define raw `events[].charts`. Every raw chart has `continuationStartIndex=candles.length`, `finalExitMarker=null`, and `continuationStatus=NONE`, and never includes future candles.

```json
{
  "sequence": 1,
  "type": "INITIAL_ENTRY",
  "fill": {"tradeId": 991, "executedAtEpochMs": 1789691402123, "price": 60123.45},
  "charts": {"5m": {
    "marker": {"executedAtEpochMs": 1789691402123, "price": 60123.45},
    "candles": [{"openTimeEpochSeconds": 1789691400, "close": 60150}]
  }}
}
```

The existing `events` array keeps its raw fill/event candle range and semantics. The new `actions` field is an additive presentation array and is `[]`, never `null`, when empty. Only `charts.*.finalExitMarker` is nullable when the exit is outside the displayed range.

```json
{
  "episode": {"id": 4102, "symbol": "BTCUSDT", "outcome": "PROFIT"},
  "events": [{"sequence": 10, "type": "PARTIAL_EXIT", "fill": {"orderId": 881}}],
  "actions": [{
    "id": "4102:10-19",
    "sequence": 3,
    "type": "FINAL_EXIT",
    "orderId": 881,
    "fillCount": 10,
    "totalAllocatedQuantity": 0.50,
    "weightedAveragePrice": 60123.45,
    "summedAllocatedRealizedPnl": 42.10,
    "summedAllocatedCommission": 0.28,
    "firstExecutedAtEpochMs": 1789691402100,
    "lastExecutedAtEpochMs": 1789691402999,
    "positionQuantityAfter": 0,
    "aggregated": true,
    "representativeEventSequence": 19,
    "charts": {"5m": {
      "timeframe": "5m",
      "marker": {"executedAtEpochMs": 1789691402999, "price": 60123.45},
      "candles": [],
      "continuationStartIndex": 0,
      "finalExitMarker": null,
      "continuationStatus": "NONE"
    }}
  }]
}
```

- `id` is an opaque `{episodeId}:{firstRawEventSequence}-{lastRawEventSequence}` string; clients must not parse it.
- `type` is `INITIAL_ENTRY | SCALE_IN | PARTIAL_EXIT | FINAL_EXIT`.
- Consecutive entry events or consecutive exit events with the same `orderId` inside one episode are grouped. Follow-up `SCALE_IN` fills for the order that starts with `INITIAL_ENTRY` become one `INITIAL_ENTRY` action. Later entry orders remain separate, while consecutive fills of one later order become one `SCALE_IN` action. For exits, a final `positionQuantityAfter` of zero produces one `FINAL_EXIT`; a positive remainder produces one `PARTIAL_EXIT`.
- Different order IDs are never merged, even at the same millisecond. Grouping never crosses an episode boundary, the opposite entry side of a flip, or Hedge `LONG`/`SHORT` lanes.
- Quantity is the allocated-quantity sum, price is allocated-quantity-weighted, and allocated PnL and commission are summed.
- `representativeEventSequence` points to the last raw event. Non-`INITIAL_ENTRY` action `charts` reuse that event's candles and replace only the marker with `lastExecutedAtEpochMs` and `weightedAveragePrice`. When `aggregated=true`, the UI displays this marker instead of a raw marker.
- For each of `5m`, `1h`, `4h`, `1d`, and `1w`, an `INITIAL_ENTRY` action keeps up to 240 context candles through entry and appends at most 120 candles beginning after entry. `continuationStartIndex` is the first index of the faded continuation region.
- For a closed episode, if the final-exit candle is within that timeframe's 120-candle continuation, it is included with the exact final action time and weighted-average price in `finalExitMarker`, and `continuationStatus=FINAL_EXIT_INCLUDED`. If it is beyond the cap, the chart stops at 120 continuation candles with no exit marker and `CAPPED_120`. An open episode appends up to 120 currently available candles with no exit marker and `OPEN_POSITION_120`.
- Every other action chart has `continuationStartIndex=candles.length`, `finalExitMarker=null`, and `continuationStatus=NONE`. Status values are `NONE | FINAL_EXIT_INCLUDED | CAPPED_120 | OPEN_POSITION_120`.
- Original fills remain unchanged in `events[].fill`; they are never removed or replaced by the aggregate.

The marker is exact, but a five-minute candle cannot reconstruct the tick path or the ordering of its high and low. A one-way `BOTH` fill crossing zero is split into final-exit and opposite initial-entry allocations. All realized PnL stays on the closing episode; only commission is quantity-proportional. Hedge `LONG` and `SHORT` lanes are independent and hedge over-closes are rejected.

`episode.outcome` values `PROFIT | LOSS | BREAKEVEN` describe only the sign of the result. The currently collected Binance data has no reliable explicit field proving liquidation, so the API does not expose a liquidation flag or exit reason and clients must not infer liquidation from outcome.

## Financial meaning

`GET /summary/symbols` has no query parameters. It returns totals for **all currently retained closed episodes**, including hidden and important episodes, grouped by symbol and PnL asset without currency conversion. `grossProfit` sums positive episode `netPnl`; `grossLoss` sums the absolute values of negative episode `netPnl`; signed `netPnl` is their difference. `closedEpisodeCount` also counts break-even episodes. A nonzero `incompleteFinancialEpisodeCount` means that some episodes paid commission in another asset, which is not converted into their `netPnl`. The sync rebuild updates these stored totals in the same transaction as episode reconstruction, and the migration populates them for existing retained episodes. Reads scan only the summary rows; an account with no closed episodes receives `{"items":[]}`.

```json
{"items":[{"symbol":"BTCUSDT","pnlAsset":"USDT","closedEpisodeCount":3,
  "grossProfit":13,"grossLoss":4,"netPnl":9,"incompleteFinancialEpisodeCount":0}]}
```

The summary includes realized PnL, settlement-asset commission, funding, positive/negative futures-wallet transfers, net change, and a cumulative daily series. Each transfer is classified by its own sign **before** aggregation: +500 and -300 on the same day mean deposits 500, withdrawals 300, and net transfer +200, not deposits 200 and withdrawals 0. `cumulative` remains a daily chart series, not an itemized transfer list. For individual movements, use the paginated `GET /ledger?page=1&size=10&eventType=FUTURES_WALLET_TRANSFER` response: each signed ledger event is returned separately, even when several occur on the same day. A futures-wallet transfer is not an on-chain deposit or withdrawal.

`GET /wallet-transactions?page=1&size=10&from=&to=&direction=` returns actual Binance crypto deposits and withdrawals. `direction` is `DEPOSIT | WITHDRAWAL`. Items contain `id`, `direction`, `recordId`, `asset`, `amount`, nullable `withdrawalFee`, `network`, `statusOriginal`, `statusNormalized`, nullable `txId`, `occurredAt`, and nullable `completedAt`. Addresses and address tags are never stored, returned, or logged. These Wallet records must not be merged with `/ledger` `FUTURES_WALLET_TRANSFER` records in the UI.

Raw commission is retained by asset. `commission` and `netPnl` include only commission in `pnlAsset`; other assets remain in `commissionByAsset` and set `financialsComplete=false`. Binance income does not carry hedge position side, so funding during simultaneous hedge episodes is allocated proportionally by absolute exposure. This is deterministic, not an exchange-provided exact position-side attribution.

Errors use `{"code":"...","message":"...","details":{}}`. A request before the retained cutoff returns `TRADING_JOURNAL_POLICY_RANGE_EXCEEDED` with `journalTier`, `historyYears`, `maxFills`, `maxLedgerEvents`, and `earliestAllowedAt`. Other important codes include `TRADING_CONNECTION_NOT_FOUND`, `TRADING_CONNECTION_NOT_ACTIVE`, `TRADING_ENCRYPTION_KEY_UNAVAILABLE`, `TRADING_CREDENTIAL_DECRYPTION_FAILED`, `BINANCE_CREDENTIAL_VALIDATION_FAILED`, `TRADING_INVALID_REQUEST`, `TRADING_INVALID_CURSOR`, `TRADING_SYNC_NOT_FOUND`, and `TRADING_EPISODE_NOT_FOUND`.
