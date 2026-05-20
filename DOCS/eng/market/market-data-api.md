# Market Data API

## Purpose
Define the REST API contract used by the frontend chart page (`/charts`) to query Binance kline/candle data stored by the backend.

The current implementation is a public read API in `weasel-api`. Candle data is read from the shared `weasel-core` market tables.

## Implementation Location

```text
weasel-api/src/main/java/wcwdfu/weasel/market/api/MarketController.java
weasel-api/src/main/java/wcwdfu/weasel/market/service/MarketDataQueryService.java
weasel-api/src/main/java/wcwdfu/weasel/market/api/MarketApiExceptionHandler.java
weasel-api/src/main/java/wcwdfu/weasel/market/api/response/*
```

Core query support:

```text
weasel-core/src/main/java/wcwdfu/weasel/market/symbol/infra/MarketSymbolRepository.java
weasel-core/src/main/java/wcwdfu/weasel/market/candle/infra/KlineIntervalRepository.java
weasel-core/src/main/java/wcwdfu/weasel/market/candle/infra/KlineCandleRepository.java
```

Security:

```text
GET /api/v1/market/**
```

This path is allowed without authentication in `SecurityConfig`.

## API 1. Market Catalog

```text
GET /api/v1/market/catalog
```

The frontend uses this API to build asset class, exchange, instrument type, symbol, and timeframe selectors.

### Response Example

```json
{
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
      "id": "spot",
      "label": "Spot",
      "assetClass": "crypto",
      "exchange": "BINANCE",
      "market": "spot"
    },
    {
      "id": "perpetual",
      "label": "Perpetual Futures",
      "assetClass": "crypto",
      "exchange": "BINANCE",
      "market": "futures"
    }
  ],
  "symbols": [
    {
      "id": "binance-spot-btcusdt",
      "assetClass": "crypto",
      "exchange": "BINANCE",
      "instrumentType": "spot",
      "market": "spot",
      "symbol": "BTCUSDT",
      "displayName": "BTC/USDT",
      "baseSymbol": "BTC",
      "quoteSymbol": "USDT",
      "dataProvider": "binance",
      "supportedTimeframes": ["5m", "15m", "30m", "1h", "2h", "4h", "6h", "8h", "12h", "1d", "3d", "1w"]
    }
  ]
}
```

### Catalog Rules
- `assetClasses`, `exchanges`, and `instrumentTypes` are currently generated for Binance crypto.
- `symbols` is generated from `market_symbol` rows where `exchange = BINANCE`.
- `supportedTimeframes` is generated from enabled `kline_interval` rows that are included in the backend-supported order.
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
```

### Listing ID Rules
Candle queries use `symbols[].id` from the catalog instead of raw symbol strings.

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
```

## API 2. Candle Range Query

```text
GET /api/v1/market/candles?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}
```

Candle queries are time-range based, not latest-N based.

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
  "instrumentType": "spot",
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
```

## Current Limits And Next Improvements
- Catalog returns symbols from `market_symbol`; it does not yet filter by whether candles actually exist for each symbol/timeframe.
- There is no max candle count guard for overly large ranges yet. This should be added as an operational safety guard after frontend integration.
- Similarity-search result overlay APIs still need separate design.

## Verification

The following commands pass:

```text
.\gradlew.bat :weasel-api:test --tests wcwdfu.weasel.market.MarketDataQueryServiceTest
.\gradlew.bat assemble -x test
```
