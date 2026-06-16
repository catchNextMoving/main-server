# 검색엔진 서버 연동 계약

이 문서는 검색엔진 서버가 메인서버와 연동할 때 참고할 요청/응답 계약을 정의한다.

현재 메인서버는 검색엔진 서버를 아직 호출하지 않는다. 검색 요청은 `chart_search_request`로 저장한 뒤 mock job이 결과를 만든다. 이 문서는 mock을 실제 검색엔진 서버 호출로 교체할 때 맞출 계약 초안이다.

## 용어
```text
메인서버       Spring API 서버. 채팅, 파일 저장, DB 저장, SSE/polling 응답을 담당한다.
검색엔진 서버  차트 이미지 분석, feature 추출, prompt intent 추출, 후보 검색, 랭킹을 담당한다.
```

기존 문서의 `분석 서버`, `analysis server`, `Python data analysis server` 표현은 앞으로 `검색엔진 서버`로 부른다.

## 호출 방향
```text
Frontend -> Main Server -> Search Engine Server -> Main Server -> Frontend
```

프론트는 메인서버에 채팅 메시지, 검색 설정, 이미지를 보낸다. 메인서버는 사용자 권한, 파일 저장, 검색 요청 row 생성을 처리한 뒤 검색엔진 서버를 호출한다.

검색엔진 서버는 프론트와 직접 통신하지 않는다.

## 현재 메인서버 상태
구현됨:

```text
chat_thread / chat_message / chat_attachment 저장
chart_search_request 저장
chart_search_result_set 저장
ASSISTANT RUNNING 메시지 생성
mock 검색 job
SSE stream API
polling status API
ASSISTANT SUCCEEDED/FAILED 업데이트
```

미구현:

```text
검색엔진 서버 HTTP client
검색엔진 서버 호출 request/response DTO
검색엔진 서버 응답 -> chart_search_request 분석 JSON 저장
검색엔진 서버 응답 -> chart_search_result_set 저장
검색엔진 서버 장애/타임아웃 처리
```

관련 코드:

```text
weasel-api/src/main/java/wcwdfu/weasel/search/service/ChartSearchJobLauncher.java
weasel-api/src/main/java/wcwdfu/weasel/search/service/ChartSearchJobService.java
weasel-api/src/main/java/wcwdfu/weasel/search/service/MockChartSearchResultFactory.java
weasel-core/src/main/java/wcwdfu/weasel/search/domain/ChartSearchRequest.java
weasel-core/src/main/java/wcwdfu/weasel/search/domain/ChartSearchResultSet.java
```

## 메인서버 -> 검색엔진 서버
### Endpoint
```http
POST /api/v1/searches
Content-Type: multipart/form-data
```

검색엔진 서버의 실제 base URL은 메인서버 설정값으로 주입한다.

예상 설정명:

```properties
app.search-engine.base-url=http://localhost:8000
app.search-engine.timeout-seconds=60
```

### Multipart Parts
```text
request application/json
image   image/jpeg | image/png
```

`request`는 검색 메타데이터와 검색 설정을 담는다. `image`는 검색 대상 차트 이미지다.

현재 메인서버는 업로드 이미지를 저장할 때 `display.jpg`와 `preview.jpg` 변형을 만든다. 검색엔진 서버에는 기본적으로 `display` 변형을 보낸다. 추후 분석 전용 고품질 변형이 추가되면 `analysis` 변형을 우선 사용한다.

### Request JSON
```json
{
  "requestId": 100,
  "userId": 1,
  "threadId": 10,
  "userMessageId": 20,
  "imageAttachmentId": 30,
  "searchMode": "IMAGE_WITH_PROMPT",
  "prompt": "앞에서 3번 위로 쏘고 밀린 뒤 지금 4번째 시도처럼 보인다.",
  "resultLimit": 20,
  "resultOffset": 0,
  "searchPreferences": {
    "timeframeMode": "EXACT_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY"
  }
}
```

### Request Fields
```text
requestId          chart_search_request.id
userId             user_account.id
threadId           chat_thread.id
userMessageId      USER chat_message.id
imageAttachmentId  chat_attachment.id
searchMode         IMAGE_ONLY | IMAGE_WITH_PROMPT
prompt             사용자 텍스트. 없으면 null
resultLimit        10 | 20 | 30
resultOffset       0 이상 정수. 최초 검색은 0
searchPreferences  검색 범위와 필터 설정
```

### Search Preferences
```json
{
  "timeframeMode": "EXACT_TIMEFRAME",
  "symbolMode": "ANY_SYMBOL",
  "assetScope": "ANY_ASSET_CLASS",
  "instrumentTypeScope": "ANY"
}
```

허용값:

```text
timeframeMode:
- ANY_TIMEFRAME
- EXACT_TIMEFRAME
- SAME_TIME_UNIT

symbolMode:
- ANY_SYMBOL
- SAME_SYMBOL_ONLY

assetScope:
- SAME_ASSET_CLASS
- ANY_ASSET_CLASS

instrumentTypeScope:
- SAME_INSTRUMENT_TYPE
- ANY
```

메인서버는 현재 위 값들을 `chart_search_request`의 개별 컬럼과 `search_settings_json`에 저장한다.

## 검색엔진 서버 -> 메인서버
### Success Response
```http
HTTP/1.1 200 OK
Content-Type: application/json
```

```json
{
  "detectedMetadata": {
    "symbol": "BTCUSDT",
    "timeframe": "1h",
    "exchange": "BINANCE",
    "marketType": "USD_M_FUTURES",
    "confidence": 0.87
  },
  "interpretedIntent": {
    "patternType": "repeated_up_spike_rejection",
    "direction": "UP",
    "previousSpikeCount": 3,
    "currentAttempt": true,
    "tolerance": "LOOSE"
  },
  "queryFeature": {
    "featureVersion": "chart-shape-v1",
    "windowBars": 80,
    "shapeVector": [],
    "eventSummary": {
      "eventTags": ["UP_SPIKE_REJECTION", "REPEATED_SPIKE"],
      "trend": "UP_THEN_REJECT",
      "volatilityRegime": "EXPANDING"
    },
    "quality": {
      "chartRegionDetected": true,
      "score": 0.94
    }
  },
  "resultSet": {
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "results": [
      {
        "rank": 1,
        "similarityScore": 0.9123,
        "distance": 0.0877,
        "market": {
          "listingId": "binance-perp-btcusdt",
          "exchange": "BINANCE",
          "marketType": "USD_M_FUTURES",
          "market": "futures",
          "symbol": "BTCUSDT",
          "displayName": "BTC/USDT Perp",
          "timeframe": "1h"
        },
        "window": {
          "startTime": 1760000000,
          "endTime": 1760100000,
          "windowBars": 80
        },
        "outcome": {
          "afterReturn1": -0.0123,
          "afterReturn3": -0.0312,
          "afterReturn7": 0.0441,
          "maxRunup": 0.0812,
          "maxDrawdown": -0.0521
        },
        "chartTarget": {
          "listingId": "binance-perp-btcusdt",
          "timeframe": "1h",
          "startTime": 1759980000,
          "endTime": 1760140000,
          "highlightStartTime": 1760000000,
          "highlightEndTime": 1760100000
        },
        "previewFeature": null
      }
    ],
    "summary": {
      "topScore": 0.9123,
      "searchedTimeframes": ["1h", "4h"],
      "searchedMarketScope": "FUTURES_ONLY"
    }
  }
}
```

### Response Fields
```text
detectedMetadata   이미지에서 추출한 symbol, timeframe, market 등 메타데이터
interpretedIntent  prompt를 검색 조건/가중치로 해석한 결과
queryFeature       이미지에서 추출한 검색 feature
resultSet          프론트에 전달할 유사 구간 결과
```

메인서버 저장 위치:

```text
detectedMetadata  -> chart_search_request.detected_metadata_json
interpretedIntent -> chart_search_request.interpreted_intent_json
queryFeature      -> chart_search_request.query_feature_json
resultSet.summary -> chart_search_result_set.summary_json
resultSet         -> chart_search_result_set.results_json
```

## ResultSet 계약
`resultSet.results[]`는 `similarityScore` 내림차순으로 정렬한다.

필수 필드:

```text
rank
similarityScore
distance
market.listingId
market.symbol
market.displayName
market.timeframe
window.startTime
window.endTime
chartTarget.listingId
chartTarget.timeframe
chartTarget.startTime
chartTarget.endTime
chartTarget.highlightStartTime
chartTarget.highlightEndTime
```

시간 값은 Unix epoch seconds다.

프론트는 `chartTarget`으로 차트 상세 화면에 이동한다.

```text
/charts?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}&highlightStartTime={highlightStartTime}&highlightEndTime={highlightEndTime}
```

`chartPreviewLimit`는 기본 4다. 프론트는 `results[0..3]`을 차트 카드로 보여주고 나머지는 접힌 목록 또는 텍스트 목록으로 보여준다.

## Error Response
검색엔진 서버가 검색을 완료할 수 없으면 4xx 또는 5xx와 함께 아래 JSON을 반환한다.

```json
{
  "errorCode": "CHART_REGION_NOT_DETECTED",
  "errorMessage": "Chart region could not be detected.",
  "details": {
    "requestId": 100
  }
}
```

권장 errorCode:

```text
CHART_REGION_NOT_DETECTED
TIMEFRAME_REQUIRED
TIME_UNIT_REQUIRED
SYMBOL_REQUIRED
METADATA_CONFLICT
SEARCH_ENGINE_TIMEOUT
SEARCH_ENGINE_INTERNAL_ERROR
```

현재 메인서버는 실패 시 `chart_search_request.status = FAILED`로 저장하고 ASSISTANT 메시지를 FAILED로 업데이트하는 흐름만 구현되어 있다. `NEEDS_INPUT` 상태는 도메인에는 있지만 실제 검색 job 흐름에는 아직 연결되어 있지 않다.

## 메타데이터 확인 규칙
아래 경우는 검색엔진 서버가 정상 검색 대신 확인 필요 에러를 반환할 수 있다.

```text
EXACT_TIMEFRAME + timeframe unknown -> TIMEFRAME_REQUIRED
SAME_TIME_UNIT + time unit unknown  -> TIME_UNIT_REQUIRED
SAME_SYMBOL_ONLY + symbol unknown   -> SYMBOL_REQUIRED
chart region not detected           -> CHART_REGION_NOT_DETECTED
metadata conflict                   -> METADATA_CONFLICT
```

MVP에서는 메인서버가 이 응답을 `FAILED`로 처리할 수 있다. 이후 사용자에게 추가 입력을 요청하는 UX가 붙으면 `NEEDS_INPUT`으로 연결한다.

## 비기능 요구사항
```text
idempotency: requestId 기준으로 같은 요청 재시도는 같은 결과를 반환할 수 있어야 한다.
timeout: 메인서버 기본 timeout은 60초를 권장한다.
result limit: resultLimit보다 많은 결과를 반환하지 않는다.
payload size: MVP에서는 최대 30개 결과를 resultSet에 직접 담는다.
compatibility: 알 수 없는 JSON 필드는 무시할 수 있어야 한다.
```

## 구현 순서 제안
1. 검색엔진 서버에 `POST /api/v1/searches` multipart endpoint를 만든다.
2. `request` JSON을 검증하고 `image`를 수신한다.
3. 우선 mock 또는 rule-based 결과를 위 응답 형태로 반환한다.
4. 메인서버에서 mock job을 검색엔진 서버 HTTP 호출로 교체한다.
5. `detectedMetadata`, `interpretedIntent`, `queryFeature`, `resultSet` 저장을 연결한다.
6. 실패 응답과 timeout을 `FAILED` 또는 `NEEDS_INPUT` 상태로 매핑한다.
