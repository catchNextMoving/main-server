# Market Data API

## Purpose
Define the REST API contract used by the frontend chart page (`/charts`) to query catalog listings and stored kline/candle data. The current dataset is Binance-focused, but listing identity is not Binance-specific.

The current implementation is a public read API in `weasel-api`. Candle data is read from the shared `weasel-core` market tables.

## Implementation Location

```text
weasel-api/src/main/kotlin/wcwdfu/weasel/market/api/MarketController.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/market/service/MarketDataQueryService.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/market/api/MarketApiExceptionHandler.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/market/api/response/*
```

Core query support:

```text
weasel-core/src/main/kotlin/wcwdfu/weasel/market/symbol/infra/MarketSymbolRepository.kt
weasel-core/src/main/kotlin/wcwdfu/weasel/market/candle/infra/KlineIntervalRepository.kt
weasel-core/src/main/kotlin/wcwdfu/weasel/market/candle/infra/KlineCandleRepository.kt
```

Security:

```text
GET /api/v1/market/**
```

This path is allowed without authentication in `SecurityConfig`.

Time parameters use Unix seconds within the finite PostgreSQL timestamp range, from `-210866803200` through `9224318015999`. Values outside that range return `400 MARKET_INVALID_REQUEST` with the parameter name and accepted bounds.

## HTTP Response Compression

JSON from `GET /api/v1/market/candles` and `GET /api/v1/market/candles/latest` can be
transmitted as gzip by Spring Boot's embedded Tomcat connector. Query SQL, JSON fields,
numeric precision, time units, and ordering remain unchanged.

- The API's common `application.properties` sets `server.compression.enabled=true`,
  `server.compression.mime-types=application/json`, and `server.compression.min-response-size=2KB`.
  This is a MIME policy, so other `application/json` responses, including the catalog, also qualify.
- When the client accepts gzip, eligible responses carry `Content-Encoding: gzip` and
  `Vary: Accept-Encoding`; `Content-Type` remains `application/json`.
  Requests without `Accept-Encoding`, or with `identity`, an unsupported encoding, or `gzip;q=0`,
  receive uncompressed JSON.
- The 2KB threshold applies to a known `Content-Length`. Responses without a predetermined length,
  such as MVC JSON, may be compressed even when small. The application does not buffer the whole
  body just to measure its length.
- `text/event-stream` is excluded from the MIME list. Search SSE retains
  `Cache-Control: no-cache, no-transform`, `X-Accel-Buffering: no`, and event flushing.
  Binary responses such as images are also excluded.
- Browsers handle encoding negotiation and decompression, so existing `fetch` and JSON parsing
  need no frontend change, manual `Accept-Encoding` header, or gzip library.
  Raw HTTP clients must decode according to `Content-Encoding` or request `identity`.

The central proxy must preserve the request's `Accept-Encoding` and the response's
`Content-Encoding` and `Vary`. It must not clear upstream encoding negotiation or strip the
encoding header from a compressed body. Central Nginx configuration belongs to the separate
deployment repository; this implementation does not change the running proxy. Verify delivery
through that proxy separately at deployment time.

Configuration references: [Spring Boot server properties](https://docs.spring.io/spring-boot/appendix/application-properties/),
[Tomcat HTTP connector](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html).

## API 1. Market Catalog

```text
GET /api/v1/market/catalog
```

The frontend uses this API to build asset class, exchange, instrument type, symbol, and timeframe selectors.

### Response Example

```json
{
  "defaultListingId": "binance-perp-btcusdt",
  "assetClasses": [
    {
      "id": "crypto",
      "label": "Crypto"
    }
  ],
  "exchanges": [
    {
      "id": "BINANCE",
      "label": "Binance",
      "assetClasses": ["crypto"]
    }
  ],
  "instrumentTypes": [
    {
      "id": "spot_pair",
      "label": "spot_pair",
      "assetClass": "crypto",
      "exchange": "BINANCE",
      "productForm": "cash",
      "market": "spot"
    },
    {
      "id": "perpetual_future",
      "label": "perpetual_future",
      "assetClass": "crypto",
      "exchange": "BINANCE",
      "productForm": "derivative",
      "market": "futures"
    }
  ],
  "symbols": [
    {
      "id": "binance-perp-btcusdt",
      "assetClass": "crypto",
      "exchange": "BINANCE",
      "instrumentType": "perpetual_future",
      "productForm": "derivative",
      "marketType": "USD_M_FUTURES",
      "market": "futures",
      "symbol": "BTCUSDT",
      "status": "TRADING",
      "tradingSupported": true,
      "displayName": "BTC/USDT Perp",
      "baseSymbol": "BTC",
      "quoteSymbol": "USDT",
      "dataProvider": "binance",
      "currency": "USDT",
      "supportedTimeframes": ["5m", "15m", "30m", "1h", "2h", "4h", "6h", "8h", "12h", "1d", "3d", "1w", "1M", "1y"]
    }
  ]
}
```

### Catalog Rules
- `defaultListingId` is the persisted listing ID for the trading Binance USD-M BTCUSDT perpetual future.
- When that listing is absent or not in `TRADING` status, `defaultListingId` is `null`.
- A non-null `defaultListingId` always matches exactly one `symbols[].id` in the same response.
- `assetClasses`, `exchanges`, `instrumentTypes`, and `symbols` are generated from all `market_symbol` catalog rows.
- `symbols` includes both currently trading and no-longer-trading listings instead of hiding historical listings.
- `symbols[].status` is one of `TRADING`, `BREAK`, `HALT`, `DELISTED`, or `UNKNOWN`.
- `symbols[].tradingSupported` is `true` only when `status` is `TRADING`. Frontends should use this field for the current trading-supported indicator and retain non-trading listings for historical candle lookup.
- `assetClass`, exact `instrumentType`, and `productForm` are independent classifications.
- `market` is retained as a frontend compatibility field; new filtering should use `productForm` and exact `instrumentType`.
- `supportedTimeframes` is generated from enabled `kline_interval` rows that are included in the backend-supported order.
- `1M` means monthly and `1y` means yearly. Weekly/monthly/yearly results include forming candles built from available completed daily data. Boundaries use UTC and months/years follow the calendar. The response shape is unchanged.
- Current supported timeframes:

```text
5m
15m
30m
1h
2h
4h
6h
8h
12h
1d
3d
1w
1M
1y
```

### Listing ID Rules
Candle queries use the persisted `symbols[].id` from the catalog instead of parsing raw symbol strings. Listing IDs are globally stable strings supplied by the catalog.

```text
SPOT           -> binance-spot-{symbol}
USD_M_FUTURES  -> binance-perp-{symbol}
COIN_M_FUTURES -> binance-coinm-perp-{symbol}
```

Examples:

```text
binance-spot-btcusdt
binance-perp-btcusdt
binance-coinm-perp-btcusd
krx-kospi-005930
```

## API 2. Candle Range Query

```text
GET /api/v1/market/candles?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}
```

This API reads an exact time range, such as a range supplied by a search result. Its meaning is separate from the latest-N query used for initial chart loading.

### Query Parameters

| Name | Required | Description |
| --- | --- | --- |
| `listingId` | Yes | `symbols[].id` from catalog |
| `timeframe` | Yes | One value from `supportedTimeframes` |
| `startTime` | Yes | UTC epoch seconds |
| `endTime` | Yes | UTC epoch seconds |

### Query Rules
- `startTime` and `endTime` are required.
- `startTime <= endTime`.
- The query filters by `kline_candle.open_time`.
- Candles are returned in ascending time order.
- Empty ranges return `candles: []`.

### Request Example

```text
GET /api/v1/market/candles?listingId=binance-spot-btcusdt&timeframe=1h&startTime=1767229200&endTime=1767232800
```

### Response Example

```json
{
  "listingId": "binance-spot-btcusdt",
  "assetClass": "crypto",
  "exchange": "BINANCE",
  "instrumentType": "spot_pair",
  "market": "spot",
  "symbol": "BTCUSDT",
  "dataProvider": "binance",
  "timeframe": "1h",
  "candles": [
    {
      "time": 1767229200,
      "open": 93500.12,
      "high": 94210.55,
      "low": 92840.31,
      "close": 93980.44,
      "volume": 18234.42
    }
  ]
}
```

`time` is UTC epoch seconds, not a JavaScript millisecond timestamp.

## API 3. Latest Candle Query

```text
GET /api/v1/market/candles/latest?listingId={listingId}&timeframe={timeframe}&limit={limit}&endTime={endTime}
```

This API returns up to `limit` of the most recent candles that actually exist at or before `endTime`. A gap near `endTime` does not cause an empty response when older data exists.

### Query Parameters

| Name | Required | Description |
| --- | --- | --- |
| `listingId` | Yes | `symbols[].id` from catalog |
| `timeframe` | Yes | One value from `supportedTimeframes` |
| `limit` | Yes | Maximum candle count, from 1 through 5,000 |
| `endTime` | No | UTC epoch seconds; server current time when omitted |

### Query Rules

- Candles must match `listingId`, `timeframe`, and `open_time <= endTime`.
- The database query uses descending time order and `limit`; the API response is ascending by time.
- A single bounded query uses the `(market_symbol_id, interval_code, open_time)` composite primary key/index instead of making repeated monthly range calls.
- Duplicate times are removed and the response never exceeds `limit`.
- `candles: []` is returned only when no stored history exists. If fewer than `limit` candles exist, all available candles are returned.

### Request Examples

```text
GET /api/v1/market/candles/latest?listingId=binance-spot-btcusdt&timeframe=5m&limit=200
GET /api/v1/market/candles/latest?listingId=binance-spot-btcusdt&timeframe=5m&endTime=1786114800&limit=200
```

The response shape is the same as API 2. Initial chart loading uses this API, while search-result `startTime~endTime` queries continue to use API 2.

## Error Response

Market API errors use this shape:

```json
{
  "code": "MARKET_TIMEFRAME_NOT_SUPPORTED",
  "message": "Unsupported market timeframe.",
  "details": {
    "timeframe": "10m"
  }
}
```

Current error codes:

```text
MARKET_INVALID_REQUEST
MARKET_SYMBOL_NOT_FOUND
MARKET_TIMEFRAME_NOT_SUPPORTED
MARKET_CANDLE_RANGE_TOO_LARGE
```

## Current Limits And Next Improvements
- Catalog is multi-asset capable, while the currently implemented ingestion job still supplies Binance data only.
- Catalog does not yet filter by whether candles actually exist for each symbol/timeframe.
- Candle range queries reject ranges estimated to exceed 5,000 candles.
- Latest candle query `limit` is bounded from 1 through 5,000. Bulk history traversal should use a separately designed cursor-based endpoint instead of increasing this limit.
- Similarity-search result overlay APIs still need separate design.

## Verification

Run the compression contract checks with a real local Tomcat and real controllers, without external DB or Redis:

```text
.\gradlew.bat :weasel-api:test --tests wcwdfu.weasel.market.api.MarketCandleCompressionTest --tests wcwdfu.weasel.market.api.MarketControllerCatalogContractTest --tests wcwdfu.weasel.market.MarketDataQueryServiceTest
```

The compression test loads the shipped common API configuration and substitutes only the query and
SSE subscription services. Fixtures with 380 candles (ordinary queries), 1,000 candles (additional
queries), and 5,000 candles (large-response diagnostics) cover both endpoints, gzip negotiation,
byte-for-byte equality after decompression, JSON data and numeric precision, `Vary`, and compatibility
with uncompressed requests. Query ranges and limits are checked against fixture sizes; browser-style
encoding lists, gzip quality values, empty results, and single-candle responses are also covered.
The real SSE controller must deliver an event larger than 4KB without
compression before the stream completes. The 5,000-candle fixture is not a suggested ordinary page size.

These are local transport-contract checks, not production DB, central Nginx, browser E2E, or load tests.
Production CPU cost, latency, maximum throughput, and the degree of network bottleneck improvement
remain unmeasured.
