# Binance 마켓 데이터 수집

## 목적
Binance public ZIP 파일에서 과거 kline/candle 데이터를 수집하고 정규화해서 차트 유사도 검색에 사용할 수 있게 저장한다.

현재 우선순위는 실시간 WebSocket 수집이 아니라 ZIP 기반 과거 데이터 backfill이다.

## 실행 모듈
수집 파이프라인은 `weasel-batch`가 담당한다.

시장 심볼, 수집 파일 이력, 캔들 entity와 repository는 API와 batch가 함께 조회할 수 있으므로 `weasel-core`에 둔다.

## 작업 단위
`market_data_file` row 하나를 Binance ZIP 파일 하나의 작업 단위로 본다.

예:

```text
BINANCE / SPOT / BTCUSDT / KLINES / 1h / MONTHLY / 2024-01-01
```

이 row는 아래 상태를 가진다.

```text
DISCOVERED -> DOWNLOADED -> IMPORTING -> IMPORTED
                                      -> FAILED
```

상태 의미:

```text
DISCOVERED : discover 단계에서 ZIP 존재를 확인했고 아직 적재 전
DOWNLOADED : ZIP 다운로드 완료, DB 적재 완료 전
IMPORTING  : worker가 claim해서 처리 중
IMPORTED   : 정상 적재 완료
FAILED     : 처리 실패, error_message 확인 후 재시도 필요
SKIPPED    : 스킵 처리용 상태
```

`market_data_file`은 수집 계획이자 작업 큐 역할을 한다. 동일 파일은 `market_symbol_id + data_type + interval_code + period_type + period_start` unique key로 중복 생성하지 않는다.

## 현재 Job 구조
Binance kline 수집과 검색 feature 생성은 Spring Batch Job 여덟 개로 분리되어 있다.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
ensureCandlePartitionsJob
aggregateKlineCandlesJob
generateChartWindowFeaturesJob
generateMultiScaleChartWindowFeaturesJob
```

기존 CLI 인자는 유지한다.

```text
--job=discover-monthly  -> discoverMonthlyKlineJob
--job=ingest-pending    -> ingestPendingKlineJob
--job=ingest-one        -> ingestSingleKlineFileJob
--job=discover-and-ingest -> discoverAndIngestKlineJob
--job=ensure-candle-partitions -> ensureCandlePartitionsJob
--job=aggregate-candles -> aggregateKlineCandlesJob
--job=generate-chart-window-features -> generateChartWindowFeaturesJob
--job=generate-multi-scale-chart-window-features -> generateMultiScaleChartWindowFeaturesJob
```

각 실행은 Batch metadata에 실제 Job 이름으로 남고, `requestedJob`, `marketType`, `symbol(s)`, `interval(s)`, `limit` 같은 주요 입력은 JobParameters에 기록한다.

## Job별 역할
### discoverMonthlyKlineJob
사용자가 `market_type + symbols + intervals`를 입력하면 Binance monthly kline 디렉터리 listing을 조회해 존재하는 ZIP 파일을 찾는다.

목록 조회는 Binance public data의 S3 XML listing endpoint인 `https://s3-ap-northeast-1.amazonaws.com/data.binance.vision?prefix=data/...`를 사용하고, 실제 다운로드는 `https://data.binance.vision/data/.../*.zip` URL을 사용한다.

찾은 파일 중 아직 `market_data_file`에 없는 항목만 `DISCOVERED` 상태로 생성한다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-type=SPOT --symbols=BTCUSDT,ETHUSDT --intervals=5m,1h"
```

여러 market type도 지원한다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=BTCUSDT,ETHUSDT --intervals=5m,1h"
```

`symbols=ALL`은 Binance `exchangeInfo`에서 거래 가능한 심볼을 조회한다. 현재 자동 심볼 조회는 `SPOT`, `USD_M_FUTURES`를 지원하고, `COIN_M_FUTURES`는 아직 지원하지 않는다.

`USD_M_FUTURES` 자동 조회는 `contractType=PERPETUAL`만 유지한다. `BTCUSDT_260626` 같은 분기물/만기물 계약은 의도적으로 제외한다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=3d"
```

`quote-assets`를 생략하면 기본값은 `USDT`다.

`intervals=TARGET`은 배치 수집 대상 interval인 `5m,1h,1d`를 의미한다. 나머지 차트 interval은 추후 이 기본 interval을 바탕으로 집계해서 만드는 방향이다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=TARGET"
```

대량 discovery 전에는 `--max-symbols=1` 같은 제한으로 exchangeInfo와 listing 경로를 먼저 검증할 수 있다.

### ingestPendingKlineJob
`market_data_file.status = DISCOVERED`인 row를 `limit`만큼 조회해 파일 단위로 처리한다.

해당 기간의 데이터를 적재하기 전에는 `ensureCandlePartitionsJob`으로 필요한 월별 `kline_candle` 파티션을 먼저 준비한다. ingestion은 파일 import 중 파티션을 생성하지 않으므로, 멀티 프로세스 worker끼리 파티션 DDL에서 충돌하지 않는다.

`statuses`를 지정하지 않으면 기본값은 `DISCOVERED`다. 즉 기존 실행 방식은 그대로 일반 pending 파일만 처리한다.

파일 하나의 처리 흐름:

```text
1. ZIP 다운로드
2. market_data_file DOWNLOADED 기록
3. CSV 파싱
4. JDBC batch upsert
5. 성공 시 IMPORTED, 실패 시 FAILED 기록
```

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --limit=100"
```

조회 범위는 market type, symbol, quote asset, interval, status로 좁힐 수 있다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --symbols=BTCUSDT --intervals=3d --statuses=DISCOVERED --limit=10"
```

실패 파일은 별도 retry Job을 만들지 않고 `statuses=FAILED`로 다시 처리한다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --symbols=BTCUSDT --intervals=3d --statuses=FAILED --limit=10"
```

`symbols=ALL`은 pending ingestion에서는 symbol 필터를 걸지 않는다는 뜻이다. 이 경우 `market-types`, `quote-assets`, `intervals`, `statuses` 같은 다른 필터로 범위를 좁힌다.

`ingestPendingKlineJob`은 `FOR UPDATE SKIP LOCKED` 기반 claim을 사용한다. 같은 명령어를 여러 프로세스에서 동시에 실행해도 각 프로세스는 잠긴 row를 건너뛰고 다른 작업을 가져간다.

`limit`은 해당 프로세스가 전체 실행 동안 처리할 최대 파일 수이고, `claim-size`는 한 번에 선점하는 파일 수다. `claim-size` 기본값은 `min(limit, 500)`이다. 멀티 프로세스로 돌릴 때 `limit`을 크게 주더라도 작은 claim 묶음으로 반복 선점하므로 worker들이 작업을 나눠 가져갈 수 있다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --limit=5000 --claim-size=500"
```

대량 수집에서는 먼저 `discover-monthly`로 작업 큐를 만든 뒤, 위 `ingest-pending` 명령을 여러 터미널이나 여러 서버 프로세스에서 동시에 실행한다.

### ensureCandlePartitionsJob
지정한 월 범위에 대해 `kline_candle` 월별 파티션을 미리 생성한다. 대량 멀티 프로세스 ingestion 전에 단일 프로세스로 한 번 실행하는 용도다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --start-month=2017-01 --end-month=2026-05"
```

이 job이 성공한 뒤에는 ingestion worker들이 import 중 `CREATE TABLE ... PARTITION OF ...`를 실행하지 않고 해당 기간 candle을 insert할 수 있다.

### aggregateKlineCandlesJob
이미 저장된 기본 interval candle에서 파생 candle을 생성한다. 기본 실행은 `5m`에서 `15m`, `30m`을 만드는 분봉 집계이며, 명시 옵션으로 `1h -> 2h,4h,6h,8h,12h`와 `1d -> 3d,1w` 집계도 처리할 수 있다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --start-month=2017-01 --end-month=2026-05"
```

집계 결과는 `kline_candle` primary key 기준으로 멱등 upsert된다. 완성된 묶음만 저장한다. 예를 들어 `15m`은 `5m` candle 3개가 모두 있을 때만 만들고, `30m`은 `5m` candle 6개가 모두 있을 때만 만든다.

일봉 집계는 별도 bucket 정책을 사용한다. `3d`는 각 symbol의 최초 `1d` open time을 기준으로 3개씩 묶고, `1w`는 UTC 월요일 00:00 기준으로 묶는다.

### generateChartWindowFeaturesJob
검색엔진 서버가 사용할 `fixed_window` 과거 chart window embedding을 사전 생성한다. 입력 candle은 `kline_candle`이고, 출력은 window size별 `chart_window_feature_fixed_*` 테이블이다.

이 job은 V7 pgvector feature table과 V8 fixed table rename migration이 적용된 뒤 실행할 수 있다. PostgreSQL 서버에 pgvector가 설치되어 있지 않으면 V7 migration의 `create extension vector` 단계에서 실패한다.

V12의 `chart_window_feature_multi_scale`은 별도 `generateMultiScaleChartWindowFeaturesJob`이 채우며, 이 Job은 계속 `fixed_window` 전용이다.

로컬 검증:

```text
PostgreSQL 18.3 + pgvector 0.8.3
BTCUSDT / SPOT,USD_M_FUTURES / 1h / window_size 12 / 2024-01
368 rows generated
```

기본 대상:

```text
intervals: 1h,4h,1d,3d,1w
window-sizes: 12,24,48,72,96,120,144
feature-version: chart-window-v1
worker-count: CPU 절반, 최대 4, 최소 1
```

stride는 window size 12에서 4, 24에서 8을 사용하고, 48 이상에서는 모두 12를 사용한다.

`start-month`, `end-month`는 필수다. 기간은 UTC 기준으로 `start-month` 첫날 이상, `end-month` 다음 달 첫날 미만이다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --start-month=2017-01 --end-month=2026-05"
```

작은 검증 실행:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT --symbols=BTCUSDT --intervals=1h --window-sizes=48 --start-month=2024-01 --end-month=2024-01"
```

같은 `market_symbol_id + interval_code + window_start_time + feature_version`은 upsert되므로 재실행해도 멱등적으로 동작한다.

이 job은 기본적으로 symbol 단위 병렬 처리를 수행한다. 전체 대상 symbol을 먼저 조회한 뒤 bounded worker thread들이 symbol 목록에서 다음 작업을 하나씩 가져간다. worker 하나는 선택한 symbol의 모든 interval/window_size 조합을 처리하고 `chart_window_feature_fixed_*` 테이블에 upsert한다. 별도 queue/status 테이블은 사용하지 않으므로, 같은 범위의 job을 여러 프로세스로 동시에 실행하는 방식은 기본 운영 방식으로 보지 않는다.

`worker-count`는 동시에 처리할 symbol task 수다. 값을 명시하지 않으면 DB connection pool과 HNSW index upsert 부하를 고려해 `CPU 절반, 최대 4, 최소 1`로 결정한다. worker thread의 upsert는 task별 transaction으로 commit되므로 실패 후 재실행은 upsert 멱등성에 기대어 복구한다.

재실행 시에는 symbol/interval/window_size별로 candle 수에서 생성될 window 개수를 계산하고, 같은 기간과 `feature_version`의 feature row 수가 이미 충분하면 해당 묶음을 건너뛴다. 건너뛴 window 수는 Batch execution context의 `skippedWindowCount`에 기록한다.

### generateMultiScaleChartWindowFeaturesJob
멀티스케일 검색용 과거 chart window embedding을 별도로 생성한다. 입력은 `kline_candle`, 출력은 V12의 `chart_window_feature_multi_scale`이다. fixed-window Job과 실행 경로 및 저장 대상을 공유하지 않는다.

기본값:

```text
intervals: 1h,4h,1d,3d,1w
raw-window-sizes: 72,96,120,144
embedding-resolution: 96
feature-version: chart-multi-scale-v1
worker-count: CPU 절반, 최대 4, 최소 1
stride: 모든 raw window size에서 12
```

각 raw window는 캔들당 `price_level`, `signed_body_ratio`, `upper_wick_ratio`, `lower_wick_ratio`를 계산한 뒤 공통 96포인트, `vector(384)`로 만든다. 72는 선형 업샘플링하고, 96은 그대로 사용한다. 120/144는 공통 시간축 선형 리샘플링을 기본으로 하되 시작/끝, 전체 고점/저점, 가장 큰 수익률 변화·몸통·위아래 꼬리, prominence가 충분한 국소 반전점과 perceptual-error가 큰 구조점을 앵커로 다시 주입한다. 이 앵커 보정은 핵심 개형이 단순 축소 과정에서 사라지는 것을 막으면서 96포인트의 시간 위치 정렬을 유지한다. V12의 raw 48 파티션은 호환용으로 남지만 기본 생성 대상에서는 제외한다.

`chart-multi-scale-v1`의 구조 앵커 수는 resolution의 1/3인 32개이고, 국소 반전 prominence 기준은 전체 window 고저 범위의 1.5%다. 시작/끝과 전체 고점/저점은 최우선으로 보존하고, 나머지는 중요도와 perceptual reconstruction error 순서로 채운다. 이 상수나 선택 규칙이 바뀌면 기존 feature version을 재사용하지 않는다.

거래량·변동성 metadata는 리샘플링 결과가 아니라 원본 raw window로 계산한다. 캔들 open time이 interval 간격으로 연속되지 않는 window는 생성하지 않는다. 같은 자연키와 `feature_version`이 이미 있으면 `ON CONFLICT DO NOTHING`으로 기존 embedding을 변경하지 않는다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-multi-scale-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --start-month=2017-01 --end-month=2026-05"
```

작은 검증 실행:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-multi-scale-chart-window-features --market-types=SPOT --symbols=BTCUSDT --intervals=1h --raw-window-sizes=72,144 --target-month=2024-01"
```

### ingestSingleKlineFileJob
특정 ZIP 하나를 수동으로 import한다. 디버깅, 검증, 수동 복구용이다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-one --market-type=SPOT --symbol=BTCUSDT --interval=1h --period-type=DAILY --period-start=2024-01-01"
```

기존 `binance.ingestion.*` prefix 인자도 호환된다.

### discoverAndIngestKlineJob
사용자 편의용 통합 Job이다. `discoverMonthlyKlineStep`을 먼저 실행하고, 이어서 `ingestPendingKlineStep`을 실행한다.

심볼과 interval을 지정하면 가능한 monthly ZIP을 발견한 뒤, `limit` 개수만큼 바로 적재한다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-and-ingest --market-type=SPOT --symbols=BTCUSDT --intervals=3d --limit=1"
```

자동 심볼 조회와 target interval도 함께 사용할 수 있다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-and-ingest --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=TARGET --max-symbols=1 --limit=1"
```

주의: `ingestPendingKlineStep`은 지정한 필터 안에서 오래된 순서로 가져온다. 필터를 주지 않으면 전체 `DISCOVERED` queue가 대상이므로, 다른 pending 파일이 이미 쌓여 있다면 방금 발견한 파일보다 먼저 처리될 수 있다.

## 패키지 구조
`weasel-batch`의 Binance 배치 코드는 역할별로 나눈다.

```text
wcwdfu.weasel.batch.binance.job
  Spring Batch Job/Step 설정, 실행 Runner, CLI property helper

wcwdfu.weasel.batch.binance.aggregation
  저장된 기본 interval에서 파생 candle 생성

wcwdfu.weasel.batch.binance.dto
  Job request/result record, discovery 결과 record

wcwdfu.weasel.batch.binance.discovery
  Binance monthly ZIP discovery 로직

wcwdfu.weasel.batch.binance.ingestion
  ZIP import, pending queue 처리, CSV parsing, candle upsert, partition 준비

wcwdfu.weasel.batch.binance.infra
  Binance public data URL 생성, directory listing HTTP client, ZIP downloader, exchangeInfo client

wcwdfu.weasel.batch.search.feature
  저장된 kline_candle에서 chart window embedding 생성, metadata summary 계산, pgvector feature table upsert
```

## 저장 정책
- 과거 candle 적재는 row 단위 JPA 저장을 피하고 JDBC batch upsert를 사용한다.
- `kline_candle`은 `market_symbol_id + interval_code + open_time` primary key로 멱등성을 보장한다.
- `kline_candle`은 `open_time` 기준 월별 range partition table이다.
- 필요한 월별 파티션은 ingestion worker 실행 전에 `ensureCandlePartitionsJob`으로 준비한다.
- 파생 interval은 `aggregateKlineCandlesJob`으로 기본 interval에서 생성한다. 기본 데이터가 있으면 파생 interval을 다시 다른 파생 interval의 재료로 사용하지 않는다.
- 다운로드한 ZIP은 DB에 저장하지 않는다. DB에는 source URL, storage path, checksum, status, row count만 저장한다.

## 현재 구현 한계
- `ingestPendingKlineJob`은 `statuses`로 처리할 파일 상태를 선택할 수 있다. 기본값은 `DISCOVERED`다.
- 실패 파일 재시도는 별도 Job이 아니라 `--statuses=FAILED` 방식으로 처리한다.
- `symbols=ALL`은 `SPOT`, `USD_M_FUTURES`만 지원한다. `COIN_M_FUTURES`는 아직 없다.
- `intervals=TARGET`은 지원하며 배치 수집 대상인 `5m,1h,1d`로 해석한다. Binance 전체 interval을 뜻하는 `intervals=ALL`은 사용하지 않는다.
- ZIP 내부 CSV row를 Spring Batch row chunk로 streaming 처리하지는 않는다. 현재는 파일 단위 처리 안에서 CSV를 파싱하고 JDBC batch upsert한다.
- 병렬 worker는 DB claim으로 중복 처리를 방지하지만, 내부 스레드 풀 방식은 아직 사용하지 않는다.
- `aggregateKlineCandlesJob`은 저장된 기본 interval에서 파생 interval을 만든다. 현재 `5m -> 15m,30m`, `1h -> 2h,4h,6h,8h,12h`, `1d -> 3d,1w` 집계를 지원한다.

## 다음 개선
1. `COIN_M_FUTURES symbols=ALL` 지원
2. `startMonth`, `endMonth` optional discovery filter 추가
3. 필요 시 ZIP 내부 CSV row 단위 chunk 처리로 import step 개선
