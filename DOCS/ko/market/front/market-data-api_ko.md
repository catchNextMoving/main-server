# 마켓 데이터 API

## 목적
프론트 차트 화면(`/charts`)이 카탈로그 listing과 백엔드에 적재된 kline/candle 데이터를 조회하는 REST API 계약을 정의한다. 현재 데이터셋은 Binance 중심이지만 listing 식별 구조는 Binance 전용이 아니다.

현재 구현은 `weasel-api`의 public read API이며, 실제 캔들 데이터는 `weasel-core`의 `market_symbol`, `kline_interval`, `kline_candle` 테이블을 조회한다.

## 구현 위치

```text
weasel-api/src/main/kotlin/wcwdfu/weasel/market/api/MarketController.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/market/service/MarketDataQueryService.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/market/api/MarketApiExceptionHandler.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/market/api/response/*
```

조회에 필요한 core 보강:

```text
weasel-core/src/main/kotlin/wcwdfu/weasel/market/symbol/infra/MarketSymbolRepository.kt
weasel-core/src/main/kotlin/wcwdfu/weasel/market/candle/infra/KlineIntervalRepository.kt
weasel-core/src/main/kotlin/wcwdfu/weasel/market/candle/infra/KlineCandleRepository.kt
```

보안 설정:

```text
GET /api/v1/market/**
```

위 경로는 `SecurityConfig`에서 인증 없이 조회 가능하도록 허용한다.

시간 파라미터는 Unix 초 단위이며 PostgreSQL의 유한 timestamp 범위인 `-210866803200`부터 `9224318015999`까지 허용한다. 범위를 벗어나면 `400 MARKET_INVALID_REQUEST`와 해당 파라미터·허용 범위를 반환한다.

## HTTP 응답 압축

`GET /api/v1/market/candles`와 `GET /api/v1/market/candles/latest`의 JSON은
Spring Boot 내장 Tomcat 커넥터에서 gzip으로 전송할 수 있다. 조회 SQL, JSON 필드,
숫자 정밀도, 시간 단위와 정렬 순서는 그대로 유지한다.

- API 공통 `application.properties`에서 `server.compression.enabled=true`,
  `server.compression.mime-types=application/json`, `server.compression.min-response-size=2KB`를 사용한다.
  경로별 필터가 아니므로 catalog를 포함한 다른 `application/json` 응답에도 같은 정책이 적용된다.
- 클라이언트가 `Accept-Encoding: gzip`을 허용하면 적격 응답에 `Content-Encoding: gzip`과
  `Vary: Accept-Encoding`이 붙는다. `Content-Type`은 `application/json`이다.
  헤더가 없거나 `identity`, gzip 미지원 인코딩, `gzip;q=0`을 요청하면 비압축 JSON을 반환한다.
- 2KB 기준은 커넥터가 알고 있는 `Content-Length`에 적용된다. MVC JSON처럼 길이가 미리 정해지지
  않은 응답은 작은 본문도 압축될 수 있다. 길이를 재려고 애플리케이션에서 본문 전체를 버퍼링하지 않는다.
- `text/event-stream`은 압축 MIME 목록에 없다. 검색 SSE의 `Cache-Control: no-cache, no-transform`,
  `X-Accel-Buffering: no`와 이벤트 flush 동작을 유지한다. 이미지 등 바이너리 응답도 대상에서 제외한다.
- 브라우저가 인코딩 협상과 gzip 해제를 처리하므로 기존 `fetch`/JSON 파싱을 유지한다.
  프런트엔드에서 `Accept-Encoding`을 직접 설정하거나 gzip 해제 라이브러리를 추가할 필요가 없다.
  원시 HTTP 클라이언트는 `Content-Encoding`을 보고 압축을 해제하거나 `identity`를 요청한다.

중앙 프록시는 요청의 `Accept-Encoding`과 응답의 `Content-Encoding`, `Vary`를 보존해야 한다.
빈 `Accept-Encoding`으로 upstream 협상을 막거나 압축 본문에서 인코딩 헤더만 제거하면 안 된다.
중앙 Nginx 원본은 별도 배포 저장소에서 관리하며, 이 구현은 운영 프록시 설정을 변경하지 않는다.
프록시를 통한 실제 전달 여부는 배포 시 별도로 확인한다.

설정 근거: [Spring Boot 서버 속성](https://docs.spring.io/spring-boot/appendix/application-properties/),
[Tomcat HTTP 커넥터](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html).

## API 1. Catalog 조회

```text
GET /api/v1/market/catalog
```

프론트가 자산군, 거래소, 상품 유형, 심볼, 지원 타임프레임 선택지를 구성하기 위한 API다.

### 응답 예시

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

### Catalog 생성 규칙
- `defaultListingId`는 현재 거래 중인 Binance USD-M BTCUSDT 무기한 선물의 DB 저장 listing ID다.
- 해당 listing이 없거나 `TRADING` 상태가 아니면 `defaultListingId`는 `null`이다.
- `defaultListingId`가 null이 아니면 같은 응답의 `symbols[].id` 중 정확히 하나와 일치한다.
- `assetClasses`, `exchanges`, `instrumentTypes`, `symbols`는 모든 `market_symbol` catalog row에서 생성한다.
- `symbols`는 과거 차트 조회를 위해 현재 거래 중인 listing과 거래가 종료된 listing을 모두 포함한다.
- `symbols[].status`는 `TRADING`, `BREAK`, `HALT`, `DELISTED`, `UNKNOWN` 중 하나다.
- `symbols[].tradingSupported`는 `status`가 `TRADING`일 때만 `true`다. 프론트는 현재 거래지원 여부 표시에 이 필드를 사용하고, 거래 미지원 listing도 과거 캔들 조회용 목록에는 유지한다.
- `assetClass`, 정확한 `instrumentType`, `productForm`은 서로 독립된 분류다.
- `market`은 기존 프론트 호환 필드로 유지하며, 신규 필터는 `productForm`과 정확한 `instrumentType`을 사용한다.
- `supportedTimeframes`는 `kline_interval.enabled = true`인 값 중 백엔드가 지원하는 순서 목록에 포함된 값만 반환한다.
- `1M`은 월봉, `1y`는 년봉이다. 주·월·년봉에는 저장된 완료 일봉까지 반영한 형성 중인 봉도 포함된다. 기간 경계는 UTC이며 월·년봉은 달력 기준이다. 응답 필드 구조는 동일하다.
- 현재 지원 timeframe은 아래 14개다.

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

### Listing ID 규칙
캔들 조회는 symbol 문자열을 파싱하지 않고 catalog에 저장된 `symbols[].id`를 받는다. listing ID는 카탈로그가 제공하는 전 세계적으로 안정적인 문자열이다.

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
krx-kospi-005930
```

## API 2. 캔들 구간 조회

```text
GET /api/v1/market/candles?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}
```

이 API는 검색 결과 등에서 지정한 정확한 시간 구간을 조회한다. 일반 차트의 최초 진입에서 사용하는 최신 N개 조회와 의미가 다르다.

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

`time`은 JavaScript millisecond timestamp가 아니라 UTC epoch seconds다.

## API 3. 최신 캔들 조회

```text
GET /api/v1/market/candles/latest?listingId={listingId}&timeframe={timeframe}&limit={limit}&endTime={endTime}
```

일반 차트 최초 진입 시 `endTime` 이하에 실제로 존재하는 가장 최신 캔들을 최대 `limit`개 조회한다. 최근 구간이 비어 있어도 과거 데이터가 존재하면 빈 배열을 반환하지 않는다.

### Query Parameter

| 이름 | 필수 | 설명 |
| --- | --- | --- |
| `listingId` | O | catalog의 `symbols[].id` |
| `timeframe` | O | catalog의 `supportedTimeframes` 중 하나 |
| `limit` | O | 반환할 최대 캔들 수, 1~5,000 |
| `endTime` | X | UTC epoch seconds, 생략하면 서버 현재 시각 |

### 조회 규칙

- `listingId`, `timeframe`, `open_time <= endTime` 조건을 만족하는 최신 캔들을 조회한다.
- DB에서는 시간 내림차순과 `limit`을 적용하고, 응답은 시간 오름차순으로 반환한다.
- `(market_symbol_id, interval_code, open_time)` 복합 기본키/인덱스를 이용한 단일 제한 쿼리이므로 월별 구간을 반복 호출하지 않는다.
- 동일 시간은 중복 제거하고 최대 `limit`개만 반환한다.
- 전체 저장 이력이 없을 때만 `candles: []`를 반환하며, 이력이 `limit`보다 적으면 존재하는 만큼 반환한다.

### 요청 예시

```text
GET /api/v1/market/candles/latest?listingId=binance-spot-btcusdt&timeframe=5m&limit=200
GET /api/v1/market/candles/latest?listingId=binance-spot-btcusdt&timeframe=5m&endTime=1786114800&limit=200
```

응답 구조는 API 2의 캔들 구간 조회와 같다. 일반 차트 최초 진입은 이 API를 사용하고, 검색 결과의 `startTime~endTime` 조회는 API 2를 계속 사용한다.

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
MARKET_CANDLE_RANGE_TOO_LARGE
```

## 현재 제한과 다음 보강
- Catalog 구조는 다중 자산을 지원하지만 현재 구현된 적재 job은 Binance 데이터만 공급한다.
- Catalog는 해당 symbol/timeframe에 실제 candle이 있는지까지는 아직 필터링하지 않는다.
- Candle range query는 추정 candle 수가 5,000개를 초과하면 거부한다.
- 최신 캔들 조회의 `limit`은 1~5,000으로 제한한다. 대량 히스토리 순회가 필요하면 최신 조회의 `limit`을 키우지 않고 별도 커서 기반 페이지 조회를 설계한다.
- 유사도 검색 결과 구간을 차트에 overlay하는 API는 아직 별도 설계가 필요하다.

## 검증

외부 DB·Redis 없이 실제 로컬 Tomcat과 실제 컨트롤러를 사용하는 압축 계약 검증:

```text
.\gradlew.bat :weasel-api:test --tests wcwdfu.weasel.market.api.MarketCandleCompressionTest --tests wcwdfu.weasel.market.api.MarketControllerCatalogContractTest --tests wcwdfu.weasel.market.MarketDataQueryServiceTest
```

압축 테스트는 실제 API 공통 설정을 로드하고 조회 서비스와 SSE 구독 서비스만 대체한다.
380봉(일반 조회), 1,000봉(추가 조회), 5,000봉(대량 응답 진단) fixture로 두 경로의 gzip 협상,
압축 해제 후 비압축 본문과의 바이트 동일성, JSON 데이터·숫자 정밀도, `Vary`, 비압축 요청 호환성을 검증한다.
조회 범위와 limit은 fixture 크기에 맞춰 검사하며, 브라우저 형태의 복수 인코딩·gzip 가중치 협상과
빈 결과·1봉 응답의 호환성도 검증한다.
실제 SSE 컨트롤러의 4KB 이상 이벤트가 스트림 완료 전 비압축으로 전달되는지도 검증한다.
5,000봉을 일반 페이지 크기로 제안하는 것은 아니다.

이 검증은 전송 계약에 대한 로컬 증거이며 운영 DB 조회, 중앙 Nginx 경유, 브라우저 E2E 또는 부하 측정이 아니다.
운영 CPU 비용, 지연 시간, 최대 처리량과 네트워크 병목 개선 정도는 측정하지 않았다.
