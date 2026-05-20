# 마켓 데이터 API

## 목적
프론트 차트 화면(`/charts`)이 백엔드에 적재된 Binance kline/candle 데이터를 조회할 수 있도록 제공하는 REST API 계약을 정의한다.

현재 구현은 `weasel-api`의 public read API이며, 실제 캔들 데이터는 `weasel-core`의 `market_symbol`, `kline_interval`, `kline_candle` 테이블을 조회한다.

## 구현 위치

```text
weasel-api/src/main/java/wcwdfu/weasel/market/api/MarketController.java
weasel-api/src/main/java/wcwdfu/weasel/market/service/MarketDataQueryService.java
weasel-api/src/main/java/wcwdfu/weasel/market/api/MarketApiExceptionHandler.java
weasel-api/src/main/java/wcwdfu/weasel/market/api/response/*
```

조회에 필요한 core 보강:

```text
weasel-core/src/main/java/wcwdfu/weasel/market/symbol/infra/MarketSymbolRepository.java
weasel-core/src/main/java/wcwdfu/weasel/market/candle/infra/KlineIntervalRepository.java
weasel-core/src/main/java/wcwdfu/weasel/market/candle/infra/KlineCandleRepository.java
```

보안 설정:

```text
GET /api/v1/market/**
```

위 경로는 `SecurityConfig`에서 인증 없이 조회 가능하도록 허용한다.

## API 1. Catalog 조회

```text
GET /api/v1/market/catalog
```

프론트가 자산군, 거래소, 상품 유형, 심볼, 지원 타임프레임 선택지를 구성하기 위한 API다.

### 응답 예시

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

### Catalog 생성 규칙
- `assetClasses`, `exchanges`, `instrumentTypes`는 현재 Binance crypto 중심으로 생성한다.
- `symbols`는 `market_symbol.exchange = BINANCE`인 DB row를 기준으로 생성한다.
- `supportedTimeframes`는 `kline_interval.enabled = true`인 값 중 백엔드가 지원하는 순서 목록에 포함된 값만 반환한다.
- 현재 지원 timeframe은 아래 12개다.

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

### Listing ID 규칙
캔들 조회는 symbol 문자열만 받지 않고 catalog의 `symbols[].id`를 받는다.

```text
SPOT          -> binance-spot-{symbol}
USD_M_FUTURES -> binance-perp-{symbol}
COIN_M_FUTURES -> binance-coinm-perp-{symbol}
```

예:

```text
binance-spot-btcusdt
binance-perp-btcusdt
binance-coinm-perp-btcusd
```

## API 2. 캔들 구간 조회

```text
GET /api/v1/market/candles?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}
```

캔들 조회는 최신 N개 방식이 아니라 시간 구간 방식이다.

### Query Parameter

| 이름 | 필수 | 설명 |
| --- | --- | --- |
| `listingId` | O | catalog의 `symbols[].id` |
| `timeframe` | O | catalog의 `supportedTimeframes` 중 하나 |
| `startTime` | O | UTC epoch seconds |
| `endTime` | O | UTC epoch seconds |

### 조회 규칙
- `startTime`과 `endTime`은 필수다.
- `startTime <= endTime`이어야 한다.
- DB의 `kline_candle.open_time` 기준으로 조회한다.
- 반환 캔들은 시간 오름차순이다.
- 빈 구간은 `candles: []`로 반환한다.

### 요청 예시

```text
GET /api/v1/market/candles?listingId=binance-spot-btcusdt&timeframe=1h&startTime=1767229200&endTime=1767232800
```

### 응답 예시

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

`time`은 JavaScript millisecond timestamp가 아니라 UTC epoch seconds다.

## 에러 응답

Market API는 아래 형태의 에러 응답을 반환한다.

```json
{
  "code": "MARKET_TIMEFRAME_NOT_SUPPORTED",
  "message": "Unsupported market timeframe.",
  "details": {
    "timeframe": "10m"
  }
}
```

현재 주요 에러 코드:

```text
MARKET_INVALID_REQUEST
MARKET_SYMBOL_NOT_FOUND
MARKET_TIMEFRAME_NOT_SUPPORTED
```

## 현재 제한과 다음 보강
- Catalog는 `market_symbol` row를 기준으로 symbol을 반환한다. 해당 symbol/timeframe에 실제 candle이 있는지까지는 아직 필터링하지 않는다.
- Candle range가 지나치게 큰 경우를 제한하는 max candle count 검증은 아직 없다. 프론트 연동 후 운영 안전장치로 추가하는 것이 좋다.
- 유사도 검색 결과 구간을 차트에 overlay하는 API는 아직 별도 설계가 필요하다.

## 검증

아래 검증은 통과했다.

```text
.\gradlew.bat :weasel-api:test --tests wcwdfu.weasel.market.MarketDataQueryServiceTest
.\gradlew.bat assemble -x test
```
