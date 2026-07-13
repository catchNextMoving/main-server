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
progressive 표시: inputPattern 먼저 표시, resultSet 나중에 추가
결과 저장: top-N 후보별 row 생성 X
```

## 검색 설정
현재 백엔드 요청 객체 기준:

```json
{
  "resultLimit": 20,
  "resultOffset": 0,
  "searchPreferences": {
    "searchProfile": "fixed_window",
    "timeframeMode": "EXACT_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY"
  }
}
```

허용값:

```text
searchProfile: fixed_window
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

메인서버는 확정된 검색 범위 설정을 검색엔진 요청의 `search_options.filters`에 `timeframe_mode`, `symbol_mode`, `asset_scope`, `instrument_type_scope`로 전달한다. 검색엔진 서버는 이 값을 후보군 제한 조건으로 사용해야 한다.

## 메타데이터 규칙
```text
MVP에서는 이미지 또는 사용자 설정에서 symbol/interval/date_range를 확보해야 한다.
누락 시 검색엔진 서버는 needs_clarification과 missingFields를 반환한다.
메인서버는 `search_options.window_size`를 임의 기본값으로 채워 보내지 않는다. 프론트/사용자가 명시하지 않은 window_size는 검색엔진 서버의 메타데이터 검증을 우회하지 않도록 생략한다.
DB 원본 OHLCV 조회가 실패할 때만 image_extracted fallback을 사용할 수 있다.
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
chart_window_feature 초안 테이블
pgvector 기반 fixed_window chart window feature 테이블
fixed_window table rename V8 migration
multi_scale chart window feature 저장 스키마 V12 migration
chart_window_feature 사전 생성 batch 초기 구현
검색엔진 서버 request/response DTO와 `SearchEngineClient` 구현
검색엔진 서버 request application/json multipart part 통합 검증
검색엔진 입력용 고품질 analysis 임시 이미지 artifact
검색엔진 서버 progressive endpoint 연동
  - POST /api/v1/searches/input-pattern
  - POST /api/v1/searches/results
chart_search_request.stage / input_pattern_json / search_context_json 저장
검색 설정 searchProfile 파싱과 검색엔진 요청 전달
ASSISTANT RUNNING 메시지 생성
검색엔진 서버 단계별 호출 job
SSE stream API
polling status API
ASSISTANT INPUT_PATTERN_READY/SUCCEEDED/FAILED 업데이트
frontend resultSet mapper
```

주의:

```text
현재 chart_window_feature는 window_bars + shape_feature_json 기반 초안이다.
검색엔진 서버 최신 문서 기준의 fixed_window pgvector embedding 저장 스키마는 V7 migration에서 추가했고, V8에서 `chart_window_feature_fixed_*` 이름으로 변경한다.
fixed_window 기준은 window_size 12/24/48/72/96/120/144, 캔들당 feature 4개, vector(48/96/192/288/384/480/576), interval partition, HNSW index다.
신규 batch job `generate-chart-window-features`는 `chart_window_feature_fixed_*` table에 embedding과 metadata summary를 upsert한다.
`searchProfile`은 생략 시 `fixed_window`가 기본값이며, 현재 메인서버는 `fixed_window`만 허용한다.
V12는 `chart_window_feature_multi_scale`을 추가한다. raw window 48/72/96/120/144를 resolution 96, vector(384)로 저장하고 interval + raw window size의 25개 leaf partition마다 L2 HNSW index를 둔다. feature version은 `chart-multi-scale-v1`이다.
multi_scale batch generation은 아직 구현하지 않는다.
검색 정책은 감지 캔들 수 48 미만이면 fixed-window만, 48 이상이면 fixed-window + multi-scale 후보를 공통 reranking하는 hybrid 방식으로 확정했다. 현재 Spring의 `auto`/hybrid profile 계약과 검색엔진 routing은 아직 구현하지 않았다.
로컬 PostgreSQL 18.3에는 pgvector 0.8.3이 설치되어 있고, V7 migration과 작은 범위 feature generation 검증이 완료됐다.
검증 범위: BTCUSDT, SPOT/USD_M_FUTURES, 1h, window_size 12, 2024-01, 368 rows.
검색엔진 서버 응답 DTO는 최신 계약의 고정 필드를 typed record로 받는다. mock 결과 생성 경로는 제거했다.
`/api/v1/searches/input-pattern`의 `status=ok` 응답은 `input_pattern`과 `search_context`를 반드시 포함해야 한다. `/api/v1/searches/results`의 `status=ok` 응답은 `result_set`을 반드시 포함해야 한다. 누락 시 메인서버는 검색엔진 계약 위반으로 실패 처리한다.

Spring은 짧은 transaction 안에서 `SearchEngineSearchRequest`, `SearchEngineResultsRequest` plain DTO를 만들고, 검색엔진 HTTP 호출은 이 DTO로 수행한다. detached `ChartSearchRequest` entity를 HTTP 경계 밖으로 넘기지 않는다.

Spring은 `chart_search_request.analysis_image_json`에 저장된 임시 analysis 이미지를 `/input-pattern`에 전송한다. `chat_attachment`의 `display` 변형은 사용자 조회용 대표 파일로 유지하며, analysis 이미지 참조가 없을 때만 fallback으로 사용한다. analysis artifact는 검색 job이 더 이상 이미지를 필요로 하지 않으면 best-effort로 삭제한다.
listingId는 Spring market catalog 포맷을 사용한다. COIN_M_FUTURES는 `binance-coinm-perp-{symbol}`이며, `binance-coin-futures-{symbol}`는 현재 Spring에서 지원하지 않는다.
`SearchEngineClient`는 FastAPI/uvicorn 검색엔진 서버와의 multipart 호환성을 위해 `SimpleClientHttpRequestFactory`를 사용한다. `JdkClientHttpRequestFactory`로 되돌릴 때는 실제 검색엔진 서버 통합 smoke test를 먼저 통과해야 한다.
```

주요 코드 위치:

```text
weasel-api/src/main/java/wcwdfu/weasel/search
weasel-core/src/main/java/wcwdfu/weasel/search
DOCS/ko/search/chart-search-pipeline_ko.md
DOCS/ko/search/front/frontend-search-response_ko.md
```

## 미구현
```text
이미지 chart region 추출
이미지 feature 추출
prompt intent 추출
feature generation 운영 검증
multi_scale feature batch generation
48개 이상 query의 fixed-window + multi-scale hybrid 검색과 공통 reranking
실제 유사도 검색
검색엔진 서버 progressive endpoint live smoke test
outcome 계산 기준 확정
```

## 다음 논의 시작점
1. 실제 검색 기능이 chat/SSE/polling까지 end-to-end로 동작하는 회귀 테스트를 유지한다.
2. 검색엔진 서버 progressive endpoint를 띄운 live smoke test를 추가한다.
3. 실패 응답과 timeout을 `FAILED` 또는 `NEEDS_INPUT`으로 매핑하는 기준을 보강한다.
4. chart_window_feature_fixed_* batch generation을 운영 데이터 범위로 검증한다.

## 설계 메모
```text
Spring API 서버: chat/search orchestration, DB 저장, SSE, 권한, 응답 계약
검색엔진 서버: 이미지 분석, feature 추출, 자연어 intent 추출, 후보 검색/랭킹 후보
DB: 원본 candle, window feature, search request/result set
Frontend: 작업실 메시지 표시, SSE 수신, 상위 4개 chart card, 나머지 접힘 목록
```

검색엔진 서버는 Python/FastAPI가 현실적이다. 이미지 처리, embedding, feature extraction, vector search 실험을 Spring 내부에 넣으면 코어 API 서버가 과하게 무거워진다.
