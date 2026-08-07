# Progressive 차트 검색을 위한 검색엔진 서버 작업

이 문서는 프론트의 progressive chart search 계약에 맞추기 위해 검색엔진 서버가 추가로 제공해야 하는 산출물과 endpoint 방향을 정리한다.

프론트와 직접 통신하는 주체는 계속 Spring 메인서버다. 검색엔진 서버는 SSE, polling, 채팅 메시지 저장, 토큰/과금, 사용자 인증을 담당하지 않는다.

## 목표

```text
1. 사용자는 프론트에서 이미지 검색 요청을 한 번만 보낸다.
2. Spring은 검색 요청과 ASSISTANT 메시지를 저장한다.
3. 검색엔진 서버는 먼저 입력 차트 패턴(inputPattern)을 만들 수 있어야 한다.
4. Spring은 inputPattern을 저장하고 SSE/polling 스냅샷으로 노출한다.
5. 검색엔진 서버는 이후 유사 구간 검색 결과(resultSet)를 만든다.
6. Spring은 같은 ASSISTANT 메시지 contentJson에 resultSet을 추가한다.
```

## 결론

검색엔진 서버에서도 작업이 필요하다.

현재 `/api/v1/searches`가 이미지 분석과 최종 검색을 한 번에 수행한다면, 프론트가 원하는 “검색 완료 전 inputPattern 먼저 표시”를 정확히 만족시키기 어렵다.

운영적으로 권장하는 방향은 endpoint를 단계별로 분리하는 것이다.

```text
Spring -> Search Engine: 입력 패턴 분석
Spring <- Search Engine: inputPattern + searchContext
Spring -> Search Engine: 유사 구간 검색(inputPattern + searchContext)
Spring <- Search Engine: resultSet
```

다만 초기 호환을 위해 기존 `/api/v1/searches`는 유지할 수 있다. 이 경우 응답에 `input_pattern`과 최종 검색 결과를 함께 포함하도록 확장한다. 이 방식은 과도기 호환에는 좋지만, 검색이 끝난 뒤에야 inputPattern을 받을 수 있으므로 progressive UX의 장점은 제한된다.

## 권장 endpoint

### 1. 입력 패턴 분석

```http
POST /api/v1/searches/input-pattern
Content-Type: multipart/form-data
```

multipart parts:

```text
request application/json
image   image/jpeg | image/png
```

`request`는 기존 `/api/v1/searches`의 request part와 최대한 같은 구조를 사용한다. Spring이 같은 `chart_search_request.id`를 `request_id`로 전달한다.

응답:

```json
{
  "status": "ok",
  "request_id": "123",
  "input_pattern": {
    "assetClass": "crypto",
    "market": "BINANCE_USDT_FUTURES",
    "symbol": "BTCUSDT",
    "exchange": "BINANCE",
    "timeframe": "1w",
    "instrumentType": "perpetual_future",
    "productForm": "derivative",
    "dataProvider": "binance",
    "pointCount": 64,
    "extractionConfidence": 0.92,
    "extractionMethod": "database",
    "points": [
      { "x": 0, "y": 0.22 },
      { "x": 1, "y": 0.2 },
      { "x": 2, "y": 0.28 }
    ]
  },
  "search_context": {
    "request_id": "123",
    "symbol": "BTCUSDT",
    "timeframe": "1w",
    "market_type": "USD_M_FUTURES",
    "assetClass": "crypto",
    "instrumentType": "perpetual_future",
    "productForm": "derivative",
    "querySource": "db_ohlcv",
    "searchProfile": "fixed_window",
    "windowSize": 48,
    "distanceMetric": "l2",
    "featureVersion": "chart-window-v1",
    "featureVector": [0.0, 0.12, 0.04, 0.05]
  },
  "warnings": [],
  "missing_fields": []
}
```

Spring 처리:

```text
chart_search_request.input_pattern_json 저장
chart_search_request.search_context_json 저장
chart_search_request.stage = INPUT_PATTERN_READY
assistant contentJson.inputPattern 갱신
SSE chart-search 발행
```

`input_pattern`은 프론트 표시용이다. `search_context`는 프론트에 노출하지 않고 다음 `/results` 호출에 그대로 넘기는 내부 payload다.

### 2. 유사 구간 검색

```http
POST /api/v1/searches/results
Content-Type: application/json
```

요청:

```json
{
  "request_id": "123",
  "input_pattern": {},
  "search_context": {},
  "search_options": {}
}
```

`search_context`는 `/input-pattern` 응답에서 받은 값을 그대로 넘긴다. 검색엔진 서버는 검색 품질 손실을 피하기 위해 `input_pattern.points`보다 `search_context.featureVector`를 우선 사용할 수 있다.

응답:

```json
{
  "status": "ok",
  "request_id": "123",
  "result_set": {
    "status": "succeeded",
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "results": [
      {
        "rank": 1,
        "similarityScore": 0.38,
        "candidateListing": {
          "listingId": "binance-perp-btcusdt",
          "symbol": "BTCUSDT",
          "displayName": "BTCUSDT",
          "assetClass": "crypto",
          "exchange": "BINANCE",
          "marketType": "USD_M_FUTURES",
          "instrumentType": "perpetual_future",
          "productForm": "derivative",
          "dataProvider": "binance",
          "currency": "USDT"
        },
        "chartTarget": {
          "listingId": "binance-perp-btcusdt",
          "timeframe": "1w",
          "startTime": 1711929600,
          "endTime": 1715731200,
          "highlightStartTime": 1713139200,
          "highlightEndTime": 1715731200
        },
        "window": {
          "startTime": 1711929600,
          "endTime": 1715731200
        }
      }
    ]
  },
  "warnings": []
}
```

Spring 처리:

```text
chart_search_result_set 저장
chart_search_request.stage = COMPLETED
chart_search_request.status = SUCCEEDED
assistant contentJson.inputPattern 유지
assistant contentJson.resultSet 추가
SSE chart-search 발행
```

## 기존 endpoint 호환

기존 endpoint는 당장 제거하지 않는다.

```http
POST /api/v1/searches
Content-Type: multipart/form-data
```

호환 확장 응답:

```json
{
  "status": "ok",
  "request_id": "123",
  "input_pattern": {},
  "search_context": {},
  "result_set": {},
  "query": {},
  "search_options": {},
  "warnings": [],
  "missing_fields": [],
  "results": []
}
```

권장 정책:

```text
신규 Spring 구현은 단계별 endpoint를 우선 사용한다.
단계별 endpoint가 준비되지 않은 환경에서는 /api/v1/searches를 fallback으로 사용할 수 있다.
/api/v1/searches fallback은 progressive 표시가 아니라 최종 스냅샷 호환용으로 본다.
```

## inputPattern 필드 정책

검색엔진 서버는 가능한 한 시장 중립 필드를 사용한다.

```text
assetClass          equity | crypto | forex | commodity | index 등
market              기존 입력 호환 문자열
symbol              BTCUSDT, AAPL 등
exchange            BINANCE, NASDAQ 등
timeframe           1h, 4h, 1d, 1w 등
instrumentType      common_stock, etf, spot_pair, perpetual_future 등 정확한 상품 유형
productForm         cash | derivative | unknown
dataProvider        binance 등
pointCount          points 개수 또는 추출 기준 point 수
extractionConfidence 0.0 ~ 1.0
extractionMethod     database | database_with_image_tail | image_fallback
points              normalized pattern points
```

`assetClass`, 정확한 `instrumentType`, `productForm`은 서로 독립된 분류 축이다. 기존 `stock` 값은 `equity`로 정규화한다. 원본 이미지 정보는 nullable `sourceChart`에 보존하고, 검색 결과 listing 정보는 `candidateListing`에서만 가져온다. `candidateListing.listingId`와 `chartTarget.listingId`는 반드시 같아야 하며 레거시 `result.market` 객체는 사용하지 않는다.

`extractionMethod`는 입력 패턴 생성에 사용한 데이터 출처를 나타낸다. `database`는 DB OHLCV만 사용한 경우, `database_with_image_tail`은 DB OHLCV에 이미지에서 추출한 최근 누락 구간을 보강한 경우, `image_fallback`은 DB 범위가 충분하지 않아 이미지 인식 fallback으로 생성한 경우다.

`search_context.querySource`는 내부 검색용 필드로 유지한다. 매핑은 `database -> db_ohlcv`, `database_with_image_tail -> db_ohlcv_with_image_tail`, `image_fallback -> image_extracted`다.

`points`는 아래 형태를 우선 사용한다.

```json
[
  { "x": 0, "y": 0.22 },
  { "x": 1, "y": 0.2 }
]
```

단순 배열 `[0.22, 0.2, 0.28]`도 과도기에는 허용할 수 있지만, x축 의미와 재샘플링 기준을 보존하려면 `{x, y}` 배열이 더 낫다.

## resultSet 필드 정책

각 결과는 `/charts` 이동에 필요한 `chartTarget`을 반드시 포함한다.

필수에 가까운 필드:

```text
rank
similarityScore
market
chartTarget
window
```

`chartTarget` 시간 값은 UTC epoch seconds를 사용한다.

```text
chartTarget.startTime
chartTarget.endTime
chartTarget.highlightStartTime
chartTarget.highlightEndTime
```

`listingId` 포맷은 Spring의 market catalog와 맞춘다.

```text
SPOT           -> binance-spot-{symbol_lowercase}
USD_M_FUTURES  -> binance-perp-{symbol_lowercase}
COIN_M_FUTURES -> binance-coinm-perp-{symbol_lowercase}
```

예:

```text
binance-spot-btcusdt
binance-perp-btcusdt
binance-coinm-perp-btcusd
```

`binance:usdt_futures:BTCUSDT` 같은 colon 기반 포맷은 현재 Spring의 `/api/v1/market/catalog`, `/api/v1/market/candles`, `/charts` 이동 계약에서 지원하지 않는다.

## 실패와 추가 입력

입력 패턴 분석 실패:

```json
{
  "status": "failed",
  "request_id": "123",
  "error_code": "CHART_REGION_NOT_DETECTED",
  "error_message": "Chart region was not detected."
}
```

입력 패턴은 성공했지만 검색 실패:

```json
{
  "status": "failed",
  "request_id": "123",
  "input_pattern": {},
  "search_context": {},
  "error_code": "SEARCH_ENGINE_TIMEOUT",
  "error_message": "Search engine timed out."
}
```

이 경우 Spring은 `FAILED` assistant contentJson에도 `inputPattern`을 유지한다.

추가 입력 필요:

```json
{
  "status": "needs_clarification",
  "request_id": "123",
  "input_pattern": {},
  "search_context": {},
  "missing_fields": ["symbol", "timeframe"]
}
```

Spring은 이를 `NEEDS_INPUT`으로 매핑할 수 있다.

0건 결과는 실패가 아니다. 기존 호환을 위해 아래 방식을 우선 사용한다.

```json
{
  "status": "ok",
  "result_set": {
    "status": "not_found",
    "resultCount": 0,
    "results": []
  }
}
```

## 검색엔진 서버 작업 목록

```text
1. InputPattern Pydantic 모델 추가
2. SearchContext Pydantic 모델 추가
3. ResultSet, ResultMarket, ChartTarget Pydantic 모델 추가
4. 이미지 분석/PreparedQuery 생성 단계에서 inputPattern과 searchContext를 만들도록 로직 분리
5. 기존 SearchResult를 resultSet.results[] 계약으로 변환하는 mapper 추가
6. market_type/symbol/interval에서 assetClass, market, exchange, instrumentType, dataProvider, listingId를 만드는 정책 함수 추가
7. /api/v1/searches/input-pattern endpoint 추가
8. /api/v1/searches/results endpoint 추가
9. 기존 /api/v1/searches 응답에 input_pattern/search_context/result_set을 선택적으로 포함해 호환 확장
10. inputPattern 생성, resultSet 매핑, needs_clarification, failed, not_found 테스트 추가
```

## Spring 메인서버와 맞출 사항

```text
1. 단계별 endpoint를 바로 사용할지, 기존 /api/v1/searches fallback을 먼저 사용할지
2. listingId는 Spring market catalog 포맷을 사용한다.
3. points 표준 형태
4. needs_clarification을 어느 조건에서 반환할지
5. not_found를 resultSet.status로 둘지 별도 status로 둘지
```

현재 Spring 호환성을 기준으로는 다음을 권장한다.

```text
not_found는 SUCCEEDED + resultSet.status = "not_found"로 처리
points는 {x, y} 배열을 표준으로 사용
listingId는 /charts와 market catalog가 현재 지원하는 `binance-perp-btcusdt` 계열 포맷을 사용
기존 /api/v1/searches는 유지하고 단계별 endpoint를 신규 추가
```
