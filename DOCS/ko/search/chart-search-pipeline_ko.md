# 차트 이미지 검색 파이프라인

이 문서의 저장·SSE 흐름은 회원 작업실 검색 기준이다. 비회원 랜딩페이지의 일회성 검색은 [비회원 검색 API](guest-chart-search_ko.md)를 따른다.

이 문서는 메인 서버가 검색엔진 서버와 연동하기 위해 참고해야 하는 검색 파이프라인 책임을 정리한다.

최신 검색 로직 기준은 검색엔진 서버 문서 `DOCS/ko/search-engine/CORE_ko.md`다. 이 문서에는 메인 서버, 배치, DB 스키마가 알아야 하는 내용만 옮긴다. 이미지 분석, 자연어 해석, 후보 검색, reranking의 상세 알고리즘은 검색엔진 서버 문서를 따른다.

## 목표
```text
사용자가 작업실에 차트 이미지와 선택적 설명을 올리면
메인 서버는 요청/파일/상태를 저장하고 검색엔진 서버를 호출한다.
검색엔진 서버는 유사 과거 구간을 찾고,
메인 서버는 결과를 chart_search_request / chart_search_result_set / assistant message에 저장한다.
```

## 책임 경계
```text
메인 API 서버
- 사용자 권한 확인
- chat_message / chat_attachment 저장
- chart_search_request 생성과 상태 전이
- 검색엔진 서버 HTTP 호출
- 검색엔진 서버 응답 저장
- chart_search_result_set 저장
- ASSISTANT 메시지 업데이트
- SSE / polling 응답

weasel-batch
- 원본 OHLCV 수집과 집계
- kline_candle partition 준비
- 검색 대상 chart window feature 사전 생성
- window_size / interval별 feature table upsert

weasel-core / DB
- market_symbol, kline_interval, kline_candle 보관
- chart_search_request, chart_search_result_set 보관
- chart window embedding / metadata 저장

검색엔진 서버
- 이미지 차트 메타데이터 인식
- query chart source 결정
- 입력 패턴(inputPattern) 생성
- 검색 재사용 컨텍스트(searchContext) 생성
- query embedding 생성
- SearchOption 생성
- pgvector 후보 검색
- metadata filter 적용
- 원본 OHLCV 기반 reranking
- 최종 Top N resultSet 구성
```

## 검색 실행기 용량

테스트 계정 발급, 인증 검증의 증거 범위, 4명부터 시작하는 부하 실험 및 임시 Nginx 예외 절차는
[검색 부하 테스트 실행 절차](load-test-runbook_ko.md)를 따른다.
주 실험은 사용자별 SSE 연결을 유지하며, 각 사용자 세션 종료 후 검색별 상태 API를 한 번만 조회한다.
SSE 완료가 없으면 최종 상태 API가 성공이어도 실패다. 검색 후 fixture 정리는 일반 스레드 삭제 API와
실제 첨부 저장 루트를 검사하는 `audit-search`/`purge-search`를 사용한다. 아직 운영 검색/정리 증거는 없다.

검색 실행기는 API 인스턴스마다 `CHART_SEARCH_WORKER_COUNT`개의 고정 스레드(기본 4개)와
`CHART_SEARCH_QUEUE_CAPACITY`개의 대기열(기본 16개)을 사용한다. 실행 슬롯을 먼저 사용하고
이후 요청을 대기시킨다. 실행 스레드는 1 이상, 대기열은 0 이상이어야 한다. 대기열 0은
대기 없이 실행 슬롯이 없으면 거절하는 설정이다. 이는 계정당 동시 검색 2개 제한과 별개다.

기본값은 부하 실험의 출발점이며 처리량이나 응답시간 보장이 아니다. 검색 엔진과 DB의
수용량을 확인하지 않고 스레드를 늘리지 않는다. 대기열이 가득 차면 기존 launcher가
`FAILED / SEARCH_CAPACITY_EXCEEDED`로 종료하며, 요청 스레드에서 대신 실행하거나 조용히 버리지 않는다.
공개 코드는 DB에 저장하고 SSE, polling, 재연결 snapshot에 동일하게 전달하므로 프론트는 내부 진단
문장을 노출하지 않고 현재 언어의 요청 과다·잠시 후 재시도 안내를 표시한다. 검색 접수 HTTP 성공만으로
검색 성공을 집계하지 않는다.

튜닝할 때 `executor_active_threads`, `executor_queued_tasks`, 검색 완료 처리량, 큐 대기시간과
검색 엔진 단계별 지연을 함께 비교한다. `대기열 크기 / 완료 처리량`은 포화 상태의 대기시간을
가늠하는 근사치일 뿐 상한이 아니다. PENDING 생성 시부터 실행 lease가 흐르므로 대기가
lease(기본 120초)를 소진하지 않도록 제한한다. 배포 중 두 API 인스턴스가 겹치면 합산 실행
슬롯도 증가할 수 있다. 종료 대기 설정과 기존 실패/복구 계약은 그대로 유지한다.

## 검색 범위
MVP에서 검색엔진 서버 문서 기준으로 우선 지원하는 interval:

```text
5m
15m
30m
1h
4h
1d
3d
1w
```

MVP에서 우선 지원하는 window_size:

```text
12
24
48
72
96
120
144
168
192
216
240
```

`5m`, `15m`, `30m`은 Binance `BTCUSDT`, `ETHUSDT`의 `SPOT`, `USD_M_FUTURES`만 지원하고 window size는 144 이하로 제한한다. window size `168`, `192`, `216`, `240`은 `1d`, `3d`, `1w`에서만 지원한다.

window_size별 stride:

```text
window_size 12 -> stride 4
window_size 24 -> stride 8
window_size 48 -> stride 12
window_size 72 -> stride 12
window_size 96 -> stride 12
window_size 120 -> stride 12
window_size 144 -> stride 12
window_size 168 -> stride 12
window_size 192 -> stride 12
window_size 216 -> stride 12
window_size 240 -> stride 12
```

기존 문서의 `80봉` 기준은 최신 검색엔진 서버 문서와 다르므로 더 이상 기준으로 삼지 않는다.

프론트의 검색 환경설정은 메인서버에 저장한 뒤 검색엔진 서버 요청의 `search_options.filters`에도 전달한다.

```text
timeframe_mode: EXACT_TIMEFRAME | SAME_TIME_UNIT | ANY_TIMEFRAME
symbol_mode: SAME_SYMBOL_ONLY | ANY_SYMBOL
asset_scope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrument_type_scope: SAME_INSTRUMENT_TYPE | ANY
product_form_scope: SAME_PRODUCT_FORM | ANY
```

검색엔진 서버는 위 값을 후보군 제한 조건으로 사용해야 한다. `assetClass`, 정확한 `instrumentType`, 현물·파생 상위 형태인 `productForm(cash | derivative | unknown)`은 서로 독립적인 축이다. 일반 사용자의 현물/선물 동일 설정은 `product_form_scope`에 연결하고, 정확한 상품 유형 동일 검색만 `instrument_type_scope`를 사용한다. 예를 들어 `symbol_mode = SAME_SYMBOL_ONLY`면 query 차트에서 식별한 symbol과 같은 symbol만 검색해야 하며, 식별에 실패했을 때 전체 symbol 검색으로 넓히지 않는다. 각 범위가 `ANY`이면 대응 metadata 누락만으로 검색을 막지 않는다.

원본 이미지 정보는 `sourceChart`, 검색 후보 카탈로그 정보는 `candidateListing`으로 분리한다. 원본 종목명이나 symbol을 후보에 복사하지 않으며 `candidateListing.listingId`와 `chartTarget.listingId`는 반드시 같아야 한다. 기존 `market_symbol` 테이블은 FK 호환성을 유지하면서 `listing_id`, `display_name`, `asset_class`, `exchange`, `market_type`, `instrument_type`, `product_form`, `data_provider`, `currency`를 갖는 일반 listing 카탈로그로 확장한다. 한국 종목 코드는 앞자리 0을 보존하도록 문자열로 저장한다.

## Feature 생성 대상
원본 캔들 테이블에 직접 vector index를 걸지 않는다.

```text
kline_candle
-> interval별 정렬
-> fixed_window: window_size 단위로 구간 분할
-> stride 기준으로 이동
-> window feature embedding 생성
-> chart_window_feature_fixed_* 저장
-> interval partition별 vector index 생성

kline_candle
-> interval별 정렬
-> multi_scale: 기본 raw_window_size 72/96/120/144 구간 생성(V12의 48 파티션은 호환용)
-> 각 구간을 embedding_resolution 96으로 정규화
-> 384차원 embedding 생성
-> chart_window_feature_multi_scale 저장
-> interval_code + raw_window_size leaf partition별 vector index 생성
```

원본 캔들은 query 구간 복원, 후보 구간 복원, reranking에 사용한다. 검색 대상은 사전 생성된 chart window feature다.

## Embedding v1
MVP embedding v1은 캔들 1개당 4개 feature를 사용한다.

```text
price_level
signed_body_ratio
upper_wick_ratio
lower_wick_ratio
```

계산 기준:

```text
price_level = log(close)
normalized_price_level = (x - min) / (max - min)

signed_body_ratio = (close - open) / (high - low)
upper_wick_ratio = (high - max(open, close)) / (high - low)
lower_wick_ratio = (min(open, close) - low) / (high - low)
```

거래량은 1차 embedding에 넣지 않고 metadata filter 또는 reranking에서 반영한다.

embedding 차원:

```text
per_candle_feature_count = 4

window_size 12 -> 48 dimensions
window_size 24 -> 96 dimensions
window_size 48 -> 192 dimensions
window_size 72 -> 288 dimensions
window_size 96 -> 384 dimensions
window_size 120 -> 480 dimensions
window_size 144 -> 576 dimensions
window_size 168 -> 672 dimensions
window_size 192 -> 768 dimensions
window_size 216 -> 864 dimensions
window_size 240 -> 960 dimensions
```

## Feature 저장 스키마 방향
pgvector의 vector column과 index는 고정 차원을 전제로 하므로 서로 다른 window_size의 embedding을 하나의 vector column에 섞지 않는다.

`fixed_window` 저장 구조:

```text
chart_window_feature_fixed_12   # parent table, vector(48)
  -> chart_window_feature_fixed_12_1h
  -> chart_window_feature_fixed_12_4h
  -> chart_window_feature_fixed_12_1d
  -> chart_window_feature_fixed_12_3d
  -> chart_window_feature_fixed_12_1w

chart_window_feature_fixed_24   # parent table, vector(96)
  -> interval partitions

chart_window_feature_fixed_48   # parent table, vector(192)
  -> interval partitions

chart_window_feature_fixed_72   # parent table, vector(288)
  -> interval partitions

chart_window_feature_fixed_96   # parent table, vector(384)
  -> interval partitions

chart_window_feature_fixed_120  # parent table, vector(480)
  -> interval partitions

chart_window_feature_fixed_144  # parent table, vector(576)
  -> interval partitions

chart_window_feature_fixed_168  # parent table, vector(672)
chart_window_feature_fixed_192  # parent table, vector(768)
chart_window_feature_fixed_216  # parent table, vector(864)
chart_window_feature_fixed_240  # parent table, vector(960)
  -> 1d, 3d, 1w interval partitions only
```

각 interval partition마다 별도 HNSW index를 둔다. 144 이하 table의 `5m`, `15m`, `30m` partition에는 BTCUSDT/ETHUSDT 현물·USD-M 무기한 선물만 저장하도록 DB constraint를 둔다.

`multi_scale` 저장 구조:

```text
chart_window_feature_multi_scale  # parent table, vector(384)
  -> interval_code partition: 1h, 4h, 1d, 3d, 1w
    -> raw_window_size partition: 48, 72, 96, 120, 144
      -> leaf partition별 HNSW index
```

`embedding_resolution`은 96으로 고정하고, feature는 캔들당 4개이므로 embedding 차원은 384다. `feature_version`은 fixed-window의 `chart-window-v1`과 분리된 `chart-multi-scale-v1`을 사용한다. multi-scale table은 `exchange`, `market_type`, `symbol`을 비정규화하고 fixed-window와 동일한 거래량·변동성 summary metadata를 저장한다.

중복 방지와 멱등 upsert 기준은 `market_symbol_id + interval_code + raw_window_size + embedding_resolution + window_start_time + feature_version`이다.

저장해야 하는 metadata:

```text
market_type
symbol
interval
window_size
start_time
end_time
feature_version

price_change_pct
volatility

avg_quote_volume
max_quote_volume
total_quote_volume
volume_spike_ratio
volume_trend_slope
```

## 현재 스키마 상태
`V4__create_chart_search_tables.sql`에는 기존 `chart_window_feature` 초안 테이블이 있다.

다만 이 테이블은 실제 pgvector embedding 저장용 최종 스키마가 아니다.

현재 구조:

```text
chart_window_feature
- window_bars integer
- shape_feature_json jsonb
- event_summary_json jsonb
```

한계:

```text
pgvector vector column 없음
window_size별 vector dimension 분리 없음
interval별 partition 없음
HNSW index 없음
metadata filter용 요약 컬럼 부족
```

따라서 V4 테이블은 “임베딩 데이터를 저장할 수 있는 초안 테이블”로만 본다.

검색엔진 서버 최신 문서 기준의 `fixed_window` vector embedding 저장 스키마는 `V7__create_chart_window_vector_feature_tables.sql`에서 추가하고, `V8__rename_fixed_chart_window_feature_tables.sql`에서 fixed profile임을 드러내도록 이름을 변경한다.

V8 적용 후 구조:

```text
chart_window_feature_fixed_12   # embedding vector(48)
chart_window_feature_fixed_24   # embedding vector(96)
chart_window_feature_fixed_48   # embedding vector(192)
chart_window_feature_fixed_72   # embedding vector(288)
chart_window_feature_fixed_96   # embedding vector(384)
chart_window_feature_fixed_120  # embedding vector(480)
chart_window_feature_fixed_144  # embedding vector(576)
```

각 table은 `interval_code` 기준 list partition을 사용한다.

```text
1h
4h
1d
3d
1w
```

각 interval partition에는 `embedding vector_l2_ops` HNSW index를 둔다. Batch feature generation과 검색엔진 서버는 `chart_window_feature_fixed_*` 테이블을 기준으로 연동한다. 기존 V4 `chart_window_feature`는 legacy 초안 테이블로만 남긴다.

`V12__create_multi_scale_chart_window_feature_table.sql`은 `chart_window_feature_multi_scale`을 추가한다. 이 table은 `interval_code` 다음 `raw_window_size`로 이중 list partition하고, 25개 leaf partition 각각에 `embedding vector_l2_ops` HNSW index를 둔다. 별도 `generateMultiScaleChartWindowFeaturesJob`이 raw window를 공통 96포인트로 정규화해 이 table을 채운다. 축소되는 120/144 구간은 주요 고저점·급반전·큰 몸통과 꼬리를 구조 앵커로 보존하며, metadata는 원본 raw window에서 계산한다. 실제 hybrid 검색은 후속 구현 대상이다.

확정된 hybrid 검색 정책은 query에서 감지된 캔들 수가 48 미만이면 fixed-window만 검색하고, 48 이상이면 fixed-window와 multi-scale 후보를 함께 검색하는 것이다. 두 검색의 원본 vector distance는 직접 비교하지 않고 후보 중복 제거와 공통 reranking을 거쳐 최종 top-K를 만든다. 현재 Spring 요청 검증은 아직 `fixed_window`만 허용하므로 `auto`/hybrid routing 계약과 구현은 별도 변경이 필요하다.

V7 migration은 PostgreSQL 서버에 pgvector가 설치되어 있어야 적용된다. migration 안에는 `create extension if not exists vector;`가 있지만, 서버의 extension 디렉터리에 pgvector 파일이 없으면 Flyway가 실패한다.

로컬 검증 상태:

```text
PostgreSQL 18.3 + pgvector 0.8.3
Flyway V7 적용 완료
generate-chart-window-features 작은 범위 검증 완료
대상: BTCUSDT, SPOT/USD_M_FUTURES, 1h, window_size 12, 2024-01
생성 결과: 368 rows
```

`V8__rename_fixed_chart_window_feature_tables.sql`는 fixed table rename migration으로 추가했다. 실제 DB 적용 검증은 다음 Flyway 실행에서 확인한다.

## Batch 작업
weasel-batch에 feature generation job이 필요하다.

입력:

```text
market_type
symbol 또는 symbol 범위
interval: 5m, 15m, 30m, 1h, 4h, 1d, 3d, 1w
window_size: 12, 24, 48, 72, 96, 120, 144, 168, 192, 216, 240
feature_version
worker_count
start_time / end_time
```

처리:

```text
1. kline_candle에서 대상 OHLCV 조회
2. interval별 시간 정렬
3. window_size / stride 기준 sliding window 생성
4. embedding v1 계산
5. metadata summary 계산
6. chart_window_feature_fixed_* partition에 upsert
```

Binance candle은 24시간 연속 시계열로 취급한다. 인접 candle open time이 interval duration과 다르면 누락 구간이 포함된 window로 보고 embedding을 생성하지 않는다.

주식 일봉 feature generation은 주식 데이터 수집기가 추가될 때 별도로 구현한다. 주말과 거래소 휴장일 때문에 달력 시간에서 `interval × (window size - 1)`을 빼는 방식은 사용할 수 없다. 대상 기간 직전의 `window size - 1`개 거래 세션을 행 개수로 조회하고, 거래소 캘린더로 비정상 누락만 판별하며, stride도 거래 세션 순번 기준으로 정렬해야 한다.

feature generation은 멱등적으로 동작해야 한다. 같은 `market_symbol_id + interval + window_start_time + window_size + feature_version`을 다시 생성하면 기존 feature를 갱신한다.

feature generation batch는 기본적으로 symbol 단위 멀티스레딩으로 처리한다. 전체 symbol 목록을 먼저 선택하고, bounded worker pool의 worker들이 symbol 목록에서 다음 작업을 하나씩 가져간다. worker 하나는 해당 symbol의 모든 interval/window_size를 순차 처리하므로 같은 JVM 안에서는 symbol 작업이 중복되지 않는다. worker 수 기본값은 DB connection pool과 HNSW index upsert 부하를 고려해 `CPU 절반, 최대 4, 최소 1`로 둔다.

재실행 시에는 symbol/interval/window_size별로 candle 수에서 생성될 window 개수를 계산하고, 같은 기간과 `feature_version`의 feature row 수가 이미 충분하면 해당 묶음을 건너뛴다. 이 방식은 별도 queue/status 테이블 없이 실패 후 재실행 비용을 줄이기 위한 보수적 skip 정책이다.

현재 단계에서는 별도 queue/status 테이블을 만들지 않는다. 따라서 ingestion의 `FOR UPDATE SKIP LOCKED` 멀티프로세스 claim 방식과 달리, 같은 범위의 feature generation job을 여러 프로세스에서 동시에 실행하는 것을 기본 확장 방식으로 보지 않는다.

## 검색 이용 등급
메인서버는 검색 접수 시 [계정 이용 등급](../user/account_ko.md#이용-등급)을 계산해 `chart_search_request.account_tier`에 저장한다.
V38 migration은 기존 검색 기록과 이전 서버가 생성하는 요청의 기본값을 `FREE`로 설정한다.
`SearchEngineSearchRequest`와 `SearchEngineResultsRequest`는 저장된 등급을 최상위 `account_tier`로 전달한다.
사용자 검색 설정과 검색엔진 응답의 `search_context`는 등급의 근거가 아니다. 두 단계 호출과 자동 재시도에서는 구독을 다시 조회하지 않는다.
검색엔진 측 기능 분기와 호환 처리 기준은 [검색엔진 연동 계약](search-engine-server/search-engine-server-contract_ko.md#이용-등급-전달)을 따른다.

## 메인 서버 처리 흐름

요청별 검색엔진 선택과 배포 가능한 artifact 준비 상태는 [검색엔진 플랫폼](search-engine-platform_ko.md)을 따른다. 실험 엔진 구현과 로컬 migration은 `local` 및 `experiment/*` 브랜치에만 둔다.

V2 스키마·신규 피처 동기화·별도 운영 작업은 [검색 V2 운영](search-v2-operations_ko.md)을 따른다.

```text
1. USER chat_message / chat_attachment 저장
2. 조건을 만족하는 JPEG/PNG 업로드 바이트를 보존하는 analysis 임시 이미지 artifact 생성
3. chart_search_request PENDING 생성, analysis_image_json과 실행 owner/lease 포함
4. ASSISTANT RUNNING 메시지 저장
5. commit 후 작업 실행 시 RUNNING 전환, 단계별 `Idempotency-Key`로 POST /api/v1/searches/input-pattern 호출, image part에는 analysis 이미지 사용
6. input_pattern / search_context / effective search options와 hash 저장
7. ASSISTANT contentJson에 inputPattern 추가
8. RUNNING + stage=INPUT_PATTERN_READY SSE 발행
9. 저장한 effective search options와 단계별 `Idempotency-Key`로 검색엔진 서버 POST /api/v1/searches/results 호출
10. result_set을 chart_search_result_set과 ASSISTANT contentJson.resultSet에 저장
11. chart_search_request SUCCEEDED + stage=COMPLETED 처리
12. SSE 발행
13. 검색 job cleanup 경로에서 analysis 임시 이미지 best-effort 삭제
14. polling API는 fallback
```

검색엔진 HTTP 호출은 긴 작업이므로 DB transaction 안에서 오래 붙잡지 않는다. 메인서버는 단계별 저장 작업만 짧은 transaction으로 처리하고, SSE는 DB commit 이후 발행한다. transaction 경계를 벗어나기 전에 다음 검색엔진 호출에 필요한 plain request DTO를 만들어야 하며, 오래 걸리는 HTTP 호출은 detached JPA entity에 의존하지 않는다.

analysis 파일명·MIME·바이트와 방향 변환·HTTP 재시도·기존 JPEG 참조 호환 기준은 [분석 이미지 바이트 정책](../image/image-input-policy_ko.md#분석-이미지-바이트-정책)을 따른다.

5번 응답이 `needs_clarification` / `image_replacement_required`이면 체크포인트 저장과 `/results` 호출을 건너뛴다. `NEEDS_INPUT`, 공개 `errorCode`, code-only `warnings`, 표준 `missingFields`, 이미지 거절 여부를 같은 transaction에 저장하고 commit 이후 기존 Redis Pub/Sub → SSE 경로로 전달한다. 사용자 표시 문장은 저장·전달하지 않으며 프론트가 현재 언어로 구성한다. 재접속·polling은 DB 상태를 조회한다. 거절 이미지의 파일 삭제와 실패 시 재정리는 [이미지 입력 정책](../image/image-input-policy_ko.md)을 따른다.

## 검색엔진 응답 저장
검색엔진 서버 응답은 아래 위치에 저장한다.

```text
input_pattern
  -> chart_search_request.input_pattern_json
  -> ASSISTANT.contentJson.inputPattern

inputPattern.extractionMethod
  -> 프론트 표시용 추출 데이터 출처
  -> database | database_with_image_tail | image_fallback

search_context
  -> chart_search_request.search_context_json
  -> 다음 /api/v1/searches/results 요청 payload

effective_search_options / effective_search_options_hash
  -> chart_search_request.effective_search_options_json / effective_search_options_hash
  -> Python이 실제 적용한 옵션을 손실 없이 다음 /api/v1/searches/results에 전달

status/requestId/searchProfile/querySource/resultCount/topScore
  -> chart_search_result_set.summary_json

query/appliedOptions/warnings/missingFields
  -> chart_search_request.query_feature_json 또는 후속 스키마 확장 대상

정규화된 resultSet 전체
  -> chart_search_result_set.results_json
```

top-N 후보별 row는 MVP에서 만들지 않는다.

## 에러와 확인 필요 상태
메인 서버가 프론트에 제공하는 `FAILED` 공개 오류 코드는 아래 7개다.

```text
SEARCH_CAPACITY_EXCEEDED
SEARCH_ENGINE_UNAVAILABLE
SEARCH_ENGINE_TIMEOUT
IMAGE_ANALYSIS_FAILED
PATTERN_EXTRACTION_FAILED
INVALID_REQUEST
UNKNOWN_SEARCH_ERROR
```

현재 메인 서버는 일반 실패를 `FAILED`로 처리하고 검색엔진 서버의 내부 코드 또는 자체 실행기 포화를 공개 코드로 변환한다. 검색엔진 서버가 `needs_clarification`을 반환하면 `NEEDS_INPUT`으로 저장하고 누락 필드를 `symbol`, `timeframe`, `asset_class`, `instrument_type`, `product_form`, `image`로 정규화한다. `FAILED`와 `NEEDS_INPUT` 모두 사용자용 문장은 응답에 포함하지 않으며 프론트가 구조화된 코드로 현재 언어의 문구를 구성한다.

검색엔진 응답의 내부 code는 다음처럼 분류한다. 이 표는 전체 응답이 실패로 종료될 때 적용한다.

| 검색엔진 내부 code | 공개 오류 코드 | 분류 |
| --- | --- | --- |
| `candidate_search_failed`, `market_data_lookup_failed`, `market_symbol_lookup_failed` | `SEARCH_ENGINE_UNAVAILABLE` | DB 또는 외부 의존성의 일시 가용성 장애 |
| terminal `search_intent_interpretation_failed` | `SEARCH_ENGINE_UNAVAILABLE` | 외부 intent provider 장애. 정상 fallback warning은 실패로 바꾸지 않음 |
| `image_validation_failed`, terminal `low_image_quality`, `metadata_extraction_failed` | `IMAGE_ANALYSIS_FAILED` | 이미지 검증 또는 metadata 분석 실패 |
| `image_candle_extraction_failed`, terminal `image_tail_patch_failed` | `PATTERN_EXTRACTION_FAILED` | 캔들 또는 패턴 추출 실패 |
| `invalid_search_option`, terminal `unsupported_symbol`, 또는 응답 status `invalid_request` | `INVALID_REQUEST` | 잘못된 검색 입력 |
| `ranking_failed` | `UNKNOWN_SEARCH_ERROR` | 대응하는 공개 분류가 없는 알려진 내부 랭킹 실패 |
| 그 밖의 미확인 code | `UNKNOWN_SEARCH_ERROR` | 실제 미분류 실패 |

현재 비종결 warning 전체 목록은 `image_replacement_required`, `low_image_quality`, `missing_chart_metadata`, `low_metadata_confidence`, `db_ohlcv_not_found`, `db_ohlcv_partial_coverage`, `db_ohlcv_recent_lag`, `image_tail_patched`, `image_tail_patch_failed`, `image_extracted_fallback`, `image_candle_extraction_failed`, `partial_date_range`, `low_candidate_count`, `feature_table_not_found`, `development_adapter`, `search_intent_interpretation_failed`, `low_search_intent_confidence`, `unsupported_search_intent`, `account_tier_restricted`다. 전체 응답 status가 종결 실패가 아니면 기존 `NEEDS_INPUT`, fallback, warning 또는 0건 결과 의미를 유지한다.

Progressive HTTP machine code는 `IDEMPOTENCY_STORE_UNAVAILABLE -> SEARCH_ENGINE_UNAVAILABLE`, 재시도 소진 후 `REQUEST_IN_PROGRESS -> SEARCH_ENGINE_TIMEOUT`으로 변환한다. `IDEMPOTENCY_KEY_REQUIRED`, `INVALID_IDEMPOTENCY_KEY`, `IDEMPOTENCY_KEY_REUSED`, account tier context/mismatch, feature/context version mismatch, search options mismatch와 같은 서버 간 계약 위반은 사용자 입력 오류로 표시하지 않고 명시적으로 `UNKNOWN_SEARCH_ERROR`로 변환한다. 새로 등장한 미확인 machine code도 `UNKNOWN_SEARCH_ERROR`를 유지한다.

원본 machine code와 진단 메시지는 `chart_search_request.error_message`에 운영 분석용으로 보존하고, 예외 경로는 원인 exception도 서버 로그에 남긴다. 실패 REST 응답과 SSE `assistantContentJson`에는 이를 노출하지 않는다. 공개 코드는 `chart_search_request.error_code`와 ASSISTANT `contentJson.errorCode`에 저장하고 polling, 최종 SSE 이벤트, 재연결 snapshot에 동일하게 전달한다. 프론트는 `SEARCH_ENGINE_UNAVAILABLE`을 재시도 가능한 오류로 안내하되 초안·이미지를 보존하고 자동 재제출하지 않는다.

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
chart window feature generation batch 초기 구현
multi_scale chart window feature generation 별도 batch Job
검색엔진 서버 request/response DTO와 HTTP client 구현
검색엔진 서버 request application/json multipart part 통합 검증
검색엔진 입력용 고품질 analysis 임시 이미지 artifact
검색엔진 서버 progressive endpoint 연동
  - POST /api/v1/searches/input-pattern
  - POST /api/v1/searches/results
chart_search_request.stage / input_pattern_json / search_context_json 저장
effective_search_options_json / effective_search_options_hash 체크포인트 저장
progressive 단계별 Idempotency-Key와 400/409/503 machine code 처리
REQUEST_IN_PROGRESS / IDEMPOTENCY_STORE_UNAVAILABLE Retry-After 기반 최대 3회 시도
검색 설정 searchProfile 파싱과 검색엔진 요청 전달
ASSISTANT RUNNING 메시지 생성
검색엔진 서버 단계별 호출 job
polling status API
SSE stream API
ASSISTANT INPUT_PATTERN_READY/SUCCEEDED/FAILED 업데이트
frontend resultSet DTO 초안
```

메인서버의 검색엔진 HTTP client는 FastAPI/uvicorn 검색엔진 서버와의 multipart 호환성을 위해 `SimpleClientHttpRequestFactory`를 사용한다. `JdkClientHttpRequestFactory`로 되돌릴 때는 실제 검색엔진 서버 통합 smoke test를 먼저 통과해야 한다.

미구현:

```text
feature generation 운영 검증
48개 이상 query의 fixed-window + multi-scale hybrid 검색과 공통 reranking
```

## 작업 순서
```text
1. 실제 검색 기능이 chat/SSE/polling까지 end-to-end로 동작하는 회귀 테스트 유지
2. 실패 응답과 timeout 매핑을 보강
3. chart_window_feature_fixed_* batch generation 운영 검증
4. chart_window_feature_multi_scale batch generation 운영 데이터 검증
5. 48개 이상 query의 fixed-window + multi-scale hybrid 검색과 공통 reranking 구현
6. 주식 데이터 수집기 도입 시 거래 세션 행 기반 일봉 feature generation 구현
```
