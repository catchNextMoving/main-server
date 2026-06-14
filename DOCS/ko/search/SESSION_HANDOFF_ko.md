# Search Session Handoff

이 문서는 새 세션에서 차트 이미지 기반 검색 기능만 이어서 논의하기 위한 handoff다.

## 목표
```text
사용자가 작업실에 차트 이미지와 선택적 설명을 올리면
과거 캔들 데이터에서 유사한 차트 구간을 찾아
상위 결과를 채팅 assistant 메시지와 차트 이동 target으로 반환한다.
```

## 확정된 방향
```text
MVP 검색 입력: image required, prompt/content optional
prompt-only 검색: MVP 제외
결과 개수: 10 | 20 | 30
업데이트 경로: SSE 우선, polling fallback
결과 저장: top-N 후보별 row 생성 X
```

## 검색 설정
현재 백엔드 요청 객체 기준:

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
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

## 메타데이터 규칙
```text
symbol/date range/timeframe은 기본 필수가 아니다.
이미지만으로 차트 모양 feature를 뽑아 검색할 수 있어야 한다.
```

재질문이 필요한 경우:

```text
EXACT_TIMEFRAME인데 timeframe을 모름 -> timeframe 확인 요청
SAME_TIME_UNIT인데 시간 단위를 모름 -> 분/시간/일 단위 확인 요청
SAME_SYMBOL_ONLY인데 symbol을 모름 -> symbol 확인 요청
차트 영역 인식 실패 -> 이미지 재요청
```

## 의도 예시
사용자 설명:

```text
앞에서 3번 위로 쏘고 떨어진 뒤 지금 4번째로 쏘는 봉이 생기는 중이다.
이후 움직임이 궁금하다.
```

검색 의도:

```text
이미지 feature: 급등 wick/body, rejection, 반복 spike, 현재 진행 위치
prompt intent: "반복적으로 위로 쏘고 되돌리는 패턴", "4번째 spike 이후"
검색 대상: 과거 chart_window_feature 후보
정렬 기준: 이미지 유사도 + prompt intent 가중치
```

## 현재 구현 상태
구현됨:

```text
chat_thread / chat_message / chat_attachment
chart_search_request
chart_search_result_set
chart_window_feature
ASSISTANT RUNNING 메시지 생성
mock background search job
SSE stream API
polling status API
ASSISTANT SUCCEEDED/FAILED 업데이트
frontend resultSet DTO 초안
```

주요 코드 위치:

```text
weasel-api/src/main/java/wcwdfu/weasel/search
weasel-core/src/main/java/wcwdfu/weasel/search
DOCS/ko/search/chart-search-pipeline_ko.md
DOCS/ko/search/frontend-search-response_ko.md
```

## 미구현
```text
분석 서버 호출
이미지 chart region 추출
이미지 feature 추출
prompt intent 추출
chart_window_feature 사전 생성 batch
실제 유사도 검색
실제 결과 mapper
outcome 계산 기준 확정
```

## 다음 논의 시작점
1. `chart_window_feature`를 vector/index 기준으로 재검토한다.
2. OHLCV window normalization v1을 확정한다.
3. 자연어 `pattern_spec` schema를 확정한다.
4. feature generation batch와 feature_version 정책을 정한다.
5. MVP 검색 방식을 `event_summary filter + vector distance`로 확정한다.

## 설계 메모
```text
Spring API 서버: chat/search orchestration, DB 저장, SSE, 권한, 응답 계약
분석 서버: 이미지 분석, feature 추출, 자연어 intent 추출, 후보 검색/랭킹 후보
DB: 원본 candle, window feature, search request/result set
Frontend: 작업실 메시지 표시, SSE 수신, 상위 4개 chart card, 나머지 접힘 목록
```

분석 서버는 Python/FastAPI가 현실적이다. 이미지 처리, embedding, feature extraction, vector search 실험을 Spring 내부에 넣으면 코어 API 서버가 과하게 무거워진다.
