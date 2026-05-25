# 차트 이미지 검색 파이프라인

## 입력 정책
```text
image: required
prompt/content: optional
contentJson: required search settings
```

자연어만 있는 검색은 MVP에서 제외한다.

## 요청 설정
```json
{
  "resultLimit": 20,
  "searchPreferences": {
    "timeframeMode": "EXACT_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY"
  }
}
```

허용값:

```text
resultLimit: 10 | 20 | 30
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

## 검색 케이스
```text
image + prompt -> 이미지 feature + 자연어 intent 가중치
image only     -> 이미지 feature만 사용
load more      -> 자연어가 아니라 UI control로 처리
```

## 메타데이터 규칙
종목, 날짜 구간, timeframe은 기본 필수가 아니다.

선택된 검색 설정이 누락된 메타데이터를 요구할 때만 다시 묻는다.

```text
EXACT_TIMEFRAME && timeframe unknown -> timeframe 재질문
SAME_TIME_UNIT && time unit unknown  -> time unit 재질문
SAME_SYMBOL_ONLY && symbol unknown   -> symbol 재질문
chart region not detected            -> 이미지 재요청
```

## 비동기 처리 흐름
```text
1. USER chat_message / chat_attachment 저장
2. chart_search_request RUNNING 생성
3. ASSISTANT 메시지를 RUNNING/resultSet null로 저장
4. 이미지 feature 추출
5. content가 있으면 자연어 intent 추출
6. chart_window_feature 후보 검색
7. 유사도 정렬 및 이후 구간 outcome 계산
8. chart_search_result_set 저장
9. ASSISTANT contentJson을 SUCCEEDED 또는 FAILED로 업데이트
10. SSE로 프론트에 반영
11. polling 상태 조회 API는 fallback으로 유지
```

## Feature 초안
```text
shape vector
direction/return-like sequence
wick/body ratios
spike/rejection events
volatility expansion/compression
volume spike, if visible
intent weights
```

사전 계산 window feature:

```text
chart_window_feature
- market_symbol_id
- interval_code
- window_start_time
- window_end_time
- window_bars
- feature_version
- shape_feature_json
- event_summary_json
```

## 결과 저장
```text
chart_search_request 1 row
chart_search_result_set 1 row
MVP에서는 ASSISTANT.contentJson.resultSet에 최대 30개 결과 저장
```

top-N 후보마다 DB row를 만들지 않는다.

## 결과 표시
```text
results[0..3] -> 작은 차트 카드
results[4..n] -> 접히는 목록/텍스트 목록
```

각 결과는 `chartTarget`을 포함해야 한다.

```json
{
  "listingId": "binance-perp-btcusdt",
  "timeframe": "1h",
  "startTime": 1759980000,
  "endTime": 1760140000,
  "highlightStartTime": 1760000000,
  "highlightEndTime": 1760100000
}
```

## MVP 제외
```text
자연어만 있는 검색 요청
"20개 더 보여줘" 같은 자연어 기반 추가 조회
"2번 결과 자세히" 같은 결과 참조형 후속 질문
이전 검색 context 기반 follow-up
```

## 현재 상태
구현됨:

```text
chat_thread / chat_message / chat_attachment
chart_search_request
chart_search_result_set
chart_window_feature
ASSISTANT RUNNING 메시지 생성
백그라운드 mock 검색 job
polling 상태 조회 API
SSE stream API
ASSISTANT를 SUCCEEDED/FAILED로 업데이트
프론트 응답 DTO 초안
```

미구현:

```text
분석 서버 호출
이미지 feature 추출
유사도 검색
실제 결과 mapper
```
