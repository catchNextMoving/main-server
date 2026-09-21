# Binance USD-M Trading Journal Frontend API Contract

All endpoints are under `/api/v1/trading-journal` and use the authenticated session and SPA CSRF contract. The MVP supports Binance USDⓈ-M Futures only. API keys and secrets are never returned or logged and are stored only as AES-256-GCM ciphertext. `TRADING_JOURNAL_ENCRYPTION_KEY` must be a base64-encoded 32-byte value; missing keys and decryption failures fail closed.

Users must create a Binance key with trading and withdrawal disabled. The server validates it with a read-only account request, but users must still verify permission toggles in the Binance console.

The current model allows at most one `BINANCE + USD_M_FUTURES` connection per user. Reconnecting replaces that user's stored credentials. Connections, sync status, episode lists/details/notes, and ledger entries are all scoped through the authenticated `userAccountId`; one user cannot read or mutate another user's resources by supplying their IDs.

## Endpoints

- `POST /connection`, `GET /connection`, `DELETE /connection`
- `POST /sync`, `GET /sync/{syncId}`
- `GET /episodes?from={epochMs}&to={epochMs}&limit={1..100}&cursor={opaque}&symbol=&positionSide=&outcome=`
- `GET /episodes/{episodeId}`
- `PATCH /episodes/{episodeId}/memo`
- `GET /ledger?from={epochMs}&to={epochMs}&eventType=&limit={1..100}&cursor={opaque}`
- `GET /summary?from={epochMs}&to={epochMs}`

Disconnecting destroys credential ciphertext but retains imported fills, ledger entries, episodes, and notes.

An initial sync fixes its upper bound and divides at most three years into three non-overlapping yearly ranges. Each range requests both `/fapi/v1/trade/asyn` and `/fapi/v1/income/asyn`, for six tracked archive windows. An ambiguous request failure is not automatically retried because it can consume the monthly quota. Re-imports are idempotent through exchange identity keys.

Retrying a failed initial sync resumes the most recent failed initial job instead of creating six replacement windows. Imported windows are skipped, polling windows reuse their stored `downloadId`, and only windows that remain `REQUESTED` create a new archive request. `REQUESTING` and `REQUEST_UNCERTAIN` windows are never automatically resubmitted because doing so could consume the monthly quota twice. Archive downloads allow HTTPS Binance hosts and the explicitly known Binance CloudFront distribution only. The CSV parser accepts both API-style camelCase headers and the human-readable headers, BOM, UTC date-time strings, and asset-suffixed amounts returned by live download archives.

The frontend defaults to the most recent month and lets users choose presets or a custom range of at most three calendar years. `from` and `to` are required epoch-millisecond parameters on episode, ledger, and summary range queries. `from` is inclusive, `to` is exclusive, `from < to`, and the range must not exceed three calendar years; violations return `TRADING_INVALID_REQUEST`. The UI presents the end date as inclusive and converts it to the next boundary for the exclusive API `to` value.

Episode pages filter by the initial-entry `openedAt` and use stable `(openedAt DESC, id DESC)` keyset pagination with optional `symbol`, `positionSide`, and `outcome` filters. Ledger pages filter by `occurredAt`, use `(occurredAt DESC, id DESC)`, and accept optional `eventType=FUNDING_FEE|FUTURES_WALLET_TRANSFER|OTHER`. Each cursor fixes the first-page snapshot and complete filter hash. Summary trade PnL and commission use fill `executedAt`; funding and futures-wallet transfers use ledger-event `occurredAt`.

`GET /connection` includes `activeSyncId`. `GET /sync/{syncId}` includes `completedWindows`, `totalWindows`, and every TRADE/INCOME window with its range, status, attempt count, and public error code, allowing progress restoration after refresh.

```json
{
  "items": [{
    "id": 4102,
    "symbol": "BTCUSDT",
    "positionSide": "BOTH",
    "direction": "LONG",
    "status": "CLOSED",
    "averageEntryPrice": 60100.25,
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
    "memo": "Breakout confirmed"
  }],
  "nextCursor": "opaque-token",
  "hasMore": true
}
```

## Event chart policy

- `INITIAL_ENTRY` and `FINAL_EXIT`: up to 240 candles for each of `5m`, `1h`, `4h`, `1d`, and `1w`.
- `SCALE_IN` and `PARTIAL_EXIT`: up to 240 `5m` candles.
- Candles are ascending and end with the candle containing the fill.
- Candle times follow the existing market API and use epoch seconds.
- The separate marker preserves the exact fill `executedAtEpochMs` and price.
- Rendering the marker dot and positioning it on the chart are frontend responsibilities.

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

The existing `events` array remains the unchanged raw fill/event contract. The new `actions` field is an additive presentation array and is `[]`, never `null`, when empty. Every action field is non-null.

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
      "candles": []
    }}
  }]
}
```

- `id` is an opaque `{episodeId}:{firstRawEventSequence}-{lastRawEventSequence}` string; clients must not parse it.
- `type` is `INITIAL_ENTRY | SCALE_IN | PARTIAL_EXIT | FINAL_EXIT`.
- Only consecutive exit events with the same `orderId` inside one episode are grouped. A final `positionQuantityAfter` of zero produces one `FINAL_EXIT`; a positive remainder produces one `PARTIAL_EXIT`.
- Different order IDs are never merged, even at the same millisecond. Grouping never crosses an episode boundary, the opposite entry side of a flip, or Hedge `LONG`/`SHORT` lanes.
- `INITIAL_ENTRY` and `SCALE_IN` remain one action per raw event.
- Quantity is the allocated-quantity sum, price is allocated-quantity-weighted, and allocated PnL and commission are summed.
- `representativeEventSequence` points to the last raw event. Action `charts` reuse that event's candles and replace only the marker with `lastExecutedAtEpochMs` and `weightedAveragePrice`. When `aggregated=true`, the UI displays this marker instead of a raw marker.
- Original fills remain unchanged in `events[].fill`; they are never removed or replaced by the aggregate.

The marker is exact, but a five-minute candle cannot reconstruct the tick path or the ordering of its high and low. A one-way `BOTH` fill crossing zero is split into final-exit and opposite initial-entry allocations. All realized PnL stays on the closing episode; only commission is quantity-proportional. Hedge `LONG` and `SHORT` lanes are independent and hedge over-closes are rejected.

`episode.outcome` values `PROFIT | LOSS | BREAKEVEN` describe only the sign of the result. The currently collected Binance data has no reliable explicit field proving liquidation, so the API does not expose a liquidation flag or exit reason and clients must not infer liquidation from outcome.

## Financial meaning

The summary includes realized PnL, settlement-asset commission, funding, positive/negative futures-wallet transfers, net change, and a cumulative daily series. A futures-wallet transfer is not an on-chain deposit or withdrawal.

Raw commission is retained by asset. `commission` and `netPnl` include only commission in `pnlAsset`; other assets remain in `commissionByAsset` and set `financialsComplete=false`. Binance income does not carry hedge position side, so funding during simultaneous hedge episodes is allocated proportionally by absolute exposure. This is deterministic, not an exchange-provided exact position-side attribution.

Errors use `{"code":"...","message":"...","details":{}}`. Important codes include `TRADING_CONNECTION_NOT_FOUND`, `TRADING_CONNECTION_NOT_ACTIVE`, `TRADING_ENCRYPTION_KEY_UNAVAILABLE`, `TRADING_CREDENTIAL_DECRYPTION_FAILED`, `BINANCE_CREDENTIAL_VALIDATION_FAILED`, `TRADING_INVALID_REQUEST`, `TRADING_INVALID_CURSOR`, `TRADING_SYNC_NOT_FOUND`, and `TRADING_EPISODE_NOT_FOUND`.
