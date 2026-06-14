# 차트 이미지 검색 파이프라인

## 목표
이미지/자연어를 검색 가능한 `query feature + pattern_spec`으로 바꾸고, 미리 만든 과거 `chart_window_feature`에서 유사 window를 찾는다.

## 핵심 구조
```text
kline_candle
- 원본 OHLCV

chart_window_feature
- 과거 차트 window 1개당 1 row
- 80봉/120봉 같은 고정 window 검색 단위
- shape_vector
- event_summary
- future_return_summary

chart_window_event
- window 안의 개별 이벤트
- UP_SPIKE_REJECTION, BREAKOUT, FAKE_BREAKOUT 등
- MVP 이후 추가

chart_search_request
- 사용자 검색 요청
- 이미지
- 자연어
- interpreted_intent / pattern_spec

chart_search_result_set
- 유사 과거 구간 결과
```

`chart_window_feature`는 “패턴별 row”가 아니라 “과거 차트 구간별 검색 요약본”이다.

## 입력
```text
image: required
prompt/content: optional
contentJson: required search settings
```

MVP 제외:

```text
prompt-only search
자연어 기반 load more
결과 참조형 follow-up
이전 검색 context 기반 follow-up
```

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

## Window 생성
대상:

```text
market_symbol_id
interval_code
window_bars: 80 | 120
stride_bars: 5 또는 10
feature_version
```

각 window는 OHLCV를 잘라 아래 값을 만든다.

```text
shape_vector
event_summary
future_return_summary
```

## OHLCV 정규화
절대 가격은 버린다.

기본 방향:

```text
close_path      = log(close_i / close_0)
return_seq      = log(close_i / close_{i-1})
range_seq       = (high_i - low_i) / atr
body_seq        = abs(close_i - open_i) / atr
upper_wick_seq  = (high_i - max(open_i, close_i)) / atr
lower_wick_seq  = (min(open_i, close_i) - low_i) / atr
volume_seq      = zscore(log(volume_i + 1))
```

정규화 기준:

```text
atr: window 내부 true range 평균
scale: return std 또는 atr 기반
clip: 극단값 winsorize
resample: 80/120봉 -> 고정 길이 64 bins
```

`shape_vector`는 아래 축을 이어 붙인다.

```text
close_path
return_seq
range_seq
body_seq
upper_wick_seq
lower_wick_seq
volume_seq(optional)
```

## Event Summary
빠른 필터용 요약이다.

```text
eventTags
trend
volatilityRegime
upperSpikeCount
lowerSpikeCount
rejectionCount
breakoutAttemptCount
lastClosePosition
currentAttemptDirection
```

예:

```json
{
  "eventTags": ["UP_SPIKE_REJECTION", "REPEATED_SPIKE"],
  "trend": "UP_THEN_REJECT",
  "volatilityRegime": "EXPANDING",
  "upperSpikeCount": 3,
  "rejectionCount": 2,
  "currentAttemptDirection": "UP"
}
```

## Future Return
검색 점수에는 넣지 않는다.

결과 설명/통계용이다.

```text
afterReturn1
afterReturn3
afterReturn7
maxRunup
maxDrawdown
```

초기에는 `event_summary_json.futureReturn`에 넣을 수 있다.

추후 별도 컬럼 또는 `future_return_json` 분리 검토.

## 자연어 해석
자연어는 직접 검색하지 않는다.

LLM은 자연어를 `pattern_spec`으로 바꾼다.

입력:

```text
3번 위로 쏘고 떨어진 뒤 지금 4번째로 위로 쏘는 중
```

출력:

```json
{
  "pattern_type": "repeated_up_spike_rejection",
  "direction": "UP",
  "previous_spike_count": 3,
  "current_attempt": true,
  "tolerance": "LOOSE"
}
```

`pattern_spec` 역할:

```text
event_summary 1차 필터
similarity weight 조정
event sequence 재점수화
결과 설명 문구 생성
```

## 이미지 해석
이미지 분석 결과:

```text
chartRegion
detectedMetadata
queryFeature
```

`queryFeature`는 과거 `chart_window_feature.shape_vector`와 같은 방식으로 만든다.

필수:

```text
featureVersion
windowBars
shape_vector
event_summary
quality
```

## 메타데이터 규칙
`symbol`, `date range`, `timeframe`은 기본 필수가 아니다.

선택 설정이 요구할 때만 멈춘다.

```text
EXACT_TIMEFRAME + timeframe unknown -> TIMEFRAME_REQUIRED
SAME_TIME_UNIT + time unit unknown  -> TIME_UNIT_REQUIRED
SAME_SYMBOL_ONLY + symbol unknown   -> SYMBOL_REQUIRED
chart region not detected           -> CHART_REGION_NOT_DETECTED
metadata conflict                   -> METADATA_CONFLICT
```

## 검색 흐름
```text
1. 이미지 -> queryFeature
2. 자연어 -> pattern_spec
3. 설정/메타데이터로 universe 제한
4. event_summary로 1차 필터
5. shape_vector ANN 검색
6. chart_window_event로 sequence 재점수화
7. future_return_summary 붙임
8. resultSet 반환
```

MVP는 6번을 생략할 수 있다.

## 점수
```text
finalScore =
  shapeScore        * 0.55
+ eventSummaryScore * 0.25
+ intentScore       * 0.15
+ qualityScore      * 0.05
```

`pattern_spec`이 있으면 가중치를 조정한다.

예:

```text
repeated_up_spike_rejection:
- eventSummaryScore 비중 증가
- upperSpikeCount/rejectionCount mismatch penalty 증가
```

## 인덱스 전략
MVP:

```text
btree:
- feature_version, window_bars, interval_code
- market_symbol_id, interval_code, window_start_time

jsonb/gin:
- event_summary_json

ranking:
- 후보를 좁힌 뒤 application 또는 analysis server에서 vector distance 계산
```

대량화:

```text
pgvector:
- shape_vector vector(N)
- hnsw index
- partition key: feature_version, window_bars

jsonb/gin:
- eventTags
- trend
- volatilityRegime

btree:
- market_symbol_id
- interval_code
- window_start_time
```

검색 순서:

```text
structured filter -> event_summary filter -> ANN topK -> rerank
```

## 결과 저장
```text
chart_search_request: 1 row
chart_search_result_set: 1 row
top-N 후보별 row: 생성하지 않음
MVP result limit: max 30
```

`chart_search_request` 저장:

```text
detected_metadata_json
interpreted_intent_json
query_feature_json
```

## 결과 응답
각 결과:

```text
rank
similarityScore
distance
market
window
outcome
chartTarget
previewFeature
```

`chartTarget` 필수:

```text
listingId
timeframe
startTime
endTime
highlightStartTime
highlightEndTime
```

표시:

```text
results[0..3] -> 작은 차트 카드
results[4..n] -> 접히는 목록/텍스트 목록
```

SUCCEEDED/FAILED 응답 계약은 `DOCS/ko/search/frontend-search-response_ko.md`를 따른다.

## 처리 흐름
```text
1. USER chat_message / chat_attachment 저장
2. chart_search_request RUNNING 생성
3. ASSISTANT RUNNING 메시지 저장
4. analysis image 준비
5. 이미지 분석
6. 자연어 pattern_spec 생성
7. queryFeature / pattern_spec 저장
8. 후보 검색
9. resultSet 저장
10. ASSISTANT contentJson 업데이트
11. SSE 발행
12. polling API는 fallback
```

## 현재 상태
구현됨:

```text
chat_thread / chat_message / chat_attachment
chart_search_request
chart_search_result_set
chart_window_feature
ASSISTANT RUNNING 메시지 생성
mock background search job
polling status API
SSE stream API
ASSISTANT SUCCEEDED/FAILED 업데이트
frontend resultSet DTO 초안
```

미구현:

```text
OHLCV window feature 생성
shape_vector 저장/검색
event_summary 생성
future_return_summary 생성
pattern_spec 생성
이미지 queryFeature 추출
실제 유사도 검색
실제 result mapper
```

## 다음 작업
```text
1. chart_window_feature schema를 vector/index 기준으로 재검토
2. OHLCV window normalization v1 확정
3. pattern_spec schema 확정
4. feature generation batch 설계
5. MVP 검색: event_summary filter + vector distance
6. 대량화 검색: pgvector/HNSW 검토
```
