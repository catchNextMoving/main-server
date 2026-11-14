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
Binance kline 수집, 검색 feature 생성과 과거 데이터 감사는 독립 Spring Batch Job으로 분리되어 있다.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
ensureCandlePartitionsJob
aggregateKlineCandlesJob
generateChartWindowFeaturesJob
runDailyMarketDataPipelineJob
runManualDailyMarketDataPipelineJob
auditHistoricalBinanceDayJob
runHistoricalMonthRecoveryJob
```

지원하는 CLI alias는 다음과 같다.

```text
--job=discover-monthly  -> discoverMonthlyKlineJob
--job=ingest-pending    -> ingestPendingKlineJob
--job=ingest-one        -> ingestSingleKlineFileJob
--job=discover-and-ingest -> discoverAndIngestKlineJob
--job=ensure-candle-partitions -> ensureCandlePartitionsJob
--job=aggregate-candles -> aggregateKlineCandlesJob
--job=generate-chart-window-features -> generateChartWindowFeaturesJob
--job=run-daily-pipeline -> runDailyMarketDataPipelineJob
--job=run-manual-daily-pipeline -> runManualDailyMarketDataPipelineJob
--job=audit-historical-day -> auditHistoricalBinanceDayJob
--job=run-historical-month-recovery -> runHistoricalMonthRecoveryJob
```

각 실행은 Batch metadata에 실제 Job 이름으로 남고, `requestedJob`, `marketType`, `symbol(s)`, `interval(s)`, `limit` 같은 주요 입력은 JobParameters에 기록한다.

## Job별 역할
### runHistoricalMonthRecoveryJob
현재 `exchangeInfo`가 아니라 Data Vision 월별 kline 심볼 디렉터리를 끝까지 페이지네이션해 과거
심볼 후보를 만든다. 지정한 완료 월에 대해 각 심볼의 `5m`, `1h`, `1d` monthly ZIP 객체를 직접
확인하고, 기존 `market_data_file`이 `IMPORTED`가 아닌 심볼만 복구 manifest에 등록한다. 그 달에
신규 상장하거나 거래 종료된 심볼도 월 ZIP 내부의 실제 행만 적재하므로 날짜별 전수 조사는 하지 않는다.

복구 작업은 심볼 단위로 격리하며 다음 순서로 실행한다.

```text
monthly 5m·1h·1d 적재
→ 15m·30m, 2h·4h·6h·8h·12h, 3d·1w·1M·1y 집계
→ 대상 월에 끝나는 fixed-window Feature 생성
```

원본 ZIP은 기존 ingestion 정책에 따라 파일별 DB commit 직후 삭제한다. `V29`의
`historical_month_recovery_task`가 적재·집계·Feature 완료 시각과 결과를 저장하므로 프로세스가
중단되면 최초 미완료 단계부터 재개한다. 한 심볼의 실패는 해당 task에만 `FAILED`로 남고 다른 심볼은
계속 처리한다. 월 복구 Job 전체는 PostgreSQL advisory lock으로 한 프로세스만 실행한다.

가장 오래된 월부터 다음처럼 월 하나씩 실행한다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-historical-month-recovery --target-month=2023-07 --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --worker-count=2 --source-check-worker-count=16"
```

실제 적재 전 단일 심볼 smoke 범위:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-historical-month-recovery --target-month=2023-07 --market-types=SPOT --symbols=BTCUSDT --quote-assets=USDT --worker-count=1"
```

`target-month`는 현재 UTC 월보다 이전이어야 한다. `symbols`를 생략하거나 `ALL`로 지정하면 전체
과거 심볼을 검사한다. 월별 원격 확인 오류는 manifest 누락으로 오판하지 않고 Job을 실패시킨다.
세 원본 ZIP 중 일부만 존재하면 해당 task는 `SOURCE_INCOMPLETE`로 남겨 파생봉과 Feature를 실행하지
않는다.

Feature는 단일 월 실행마다 과거 최대 window 문맥을 읽고 해당 월 말까지 완성된 window만 생성한다.
따라서 과거 월부터 순차 실행할 때 미래 캔들을 미리 읽지 않는다. 현재 정책상 `5m`, `15m`, `30m`
Feature는 BTCUSDT와 ETHUSDT만 생성한다.

공식 월 ZIP 내부에 interval 경계에 맞는 시간 공백이 있으면 파일 전체를 버리지 않는다. 존재하는 원본
캔들을 적재하고 `market_data_file.ingestion_warning_message`에 공백 구간과 누락 interval 수를 남긴다.
파생봉은 완전한 source bucket만 생성하고 Feature는 공백을 가로지르는 window를 저장하지 않는다.
역순, interval 경계에 맞지 않는 open time, 같은 open time의 충돌 행은 계속 파일 실패로 처리한다.

#### 월별 복구 결과 관측

심볼별 단일 원천은 `historical_month_recovery_task`다. 상태는 `PENDING`, `SOURCE_INCOMPLETE`,
`INGESTING`, `AGGREGATING`, `GENERATING_FEATURES`, `COMPLETED`, `FAILED`이며 원본 파일 수,
원본 캔들 수, 파생봉 수, Feature 수, 단계별 완료 시각, 실패 단계와 오류를 저장한다. 심볼 실패를
격리하므로 Spring Batch Job이 `COMPLETED`여도 내부 task에 `FAILED`가 있을 수 있다. 운영 성공 여부는
Job 종료 코드만 보지 말고 task 상태를 함께 확인한다.

```sql
select
    task.target_month,
    symbol.market_type,
    symbol.symbol,
    task.status,
    task.available_file_count,
    task.imported_file_count,
    task.failed_file_count,
    task.source_candle_row_count,
    task.aggregated_row_count,
    task.generated_feature_count,
    task.failure_stage,
    task.error_message,
    task.updated_at
from historical_month_recovery_task task
join market_symbol symbol on symbol.id = task.market_symbol_id
where task.target_month = date '2023-07-01'
order by symbol.market_type, symbol.symbol;
```

공통 어드민의 `/api/v1/admin/batch/binance/job-executions/{executionId}`는 실행 당시 step metrics와
`historical_month_recovery_task`의 대상 월 현재 집계를 함께 반환한다. 현재 집계는 재실행으로 갱신될 수
있으므로 실행 당시 값은 step metrics, 현재 재개 상태는 `historicalRecovery`를 사용한다. 실패 심볼의
단계와 오류는 `/historical-recovery/tasks` 목록·상세 API로 확인한다. 상세 계약은
`common-binance-batch-admin_ko.md`를 따른다. 위 SQL은 운영 교차 점검용으로 유지한다.

### auditHistoricalBinanceDayJob
과거 월별 수집이 현재 `exchangeInfo` 심볼만 기준으로 실행되어 당시 거래 중이던 심볼을 빠뜨렸는지
UTC 하루 단위로 읽기 전용 검사한다. Data Vision 월별 kline 최상위 S3 listing을 `NextMarker`가 없을
때까지 페이지네이션해 과거 심볼 원장을 만들고, 선택한 quote asset 심볼마다 해당 날짜의 일별 `1d`
ZIP에 HEAD 요청을 보내 실제 존재하는 파일만 확정한다. 그 집합을 같은 날짜의 DB `1d` 캔들 보유
심볼과 일괄 비교한다.

ZIP 다운로드, `market_data_file` 생성, 캔들 적재, 파생봉과 feature 생성은 전혀 수행하지 않는다.
INFO 로그와 Step execution context에는 시장별·전체 원장 심볼 수, 해당 날짜 ZIP 존재 심볼 수, DB
보유 심볼 수와 누락 심볼 수만 남기며 심볼명 목록은 출력하지 않는다. 원격 확인 오류는 누락으로
세지 않고 Job을 실패시킨다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=audit-historical-day --target-day=2023-08-15 --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --worker-count=16"
```

이 검사는 과거에 거래된 심볼 자체가 통째로 빠졌는지 찾는 1차 감사다. DB에 `1d`는 있지만 `5m`
또는 `1h` 일부가 비어 있는 interval·캔들 단위 gap은 별도 정밀 검사가 필요하다.

### runDailyMarketDataPipelineJob
어제 UTC와 같은 scope의 과거 미완료 날짜를 오래된 순서로 계획한다. 처리 대상이 있으면 준비 단계에서 Binance `exchangeInfo`를 조회해 `market_symbol`과 생명주기 이벤트를 동기화하고, 대상일의 기대 파일 manifest를 고정한다. 이어서 ZIP/CHECKSUM 준비 상태를 검사하고 준비된 심볼을 독립적으로 `ingestion -> 파생봉 집계 -> fixed-window 생성`까지 처리한다. 별도 `sync-symbols`, `check-daily-source` Job은 제공하지 않는다.

일일 자동·수동 파이프라인은 보충한 UTC 날짜와 겹치는 feature window를 앞뒤로 다시 계산한다. 따라서 뒤 날짜가 먼저 완료된 뒤 중간 누락일이 적재되어도 그 날짜를 가로질러 끝나는 window와 V2 sidecar가 함께 복구된다. 조회에는 interval별 최대 window에 필요한 완성 캔들 문맥만 포함하고, 교체 대상은 `window_start_time < 대상일 종료` 및 `window_end_time > 대상일 시작`을 모두 만족하는 window로 제한한다. 대상일과 겹치지 않는 이후 window는 변경하지 않는다.

`3d`·`1w` 봉과 UTC 대상일의 시작이 일치하지 않아도 앞쪽 문맥을 한 봉 넉넉히 읽고, 뒤쪽은 캔들 시작 시각의 조회 상한과 종료 시각의 저장 상한을 구분한다. 동일 결과 재실행은 fixed feature와 V2 sidecar를 다시 쓰지 않는다. 이 후행 겹침 확장은 일일 파이프라인 전용이며, 독립 feature 생성 및 월별 복구는 요청 종료 시각까지만 완성된 window를 생성한다. 기존 최초 캔들보다 더 이른 이력을 추가해 stride 기준점 자체가 바뀌는 경우의 전체 재배치는 이 중간 누락일 보충 계약에 포함하지 않는다.

준비 상태는 날짜 전체가 아니라 `날짜 + 시장 + 심볼`의 `5m,1h,1d` 묶음별로 판정한다. 하나의 원격 ZIP 또는 CHECKSUM이라도 발견된 확인부터 4시간 간격 횟수를 계산하며, 3회째에는 `SOURCE_NOT_READY` 경고, 6회째에는 해당 심볼만 `STALE`로 전환한다. 준비된 다른 심볼의 ingestion은 즉시 진행할 수 있다.

기본 4개의 공유 worker thread를 사용하며 파일 ingestion은 한 실행에서 파일별 최대 2회 시도한다. 동일 pipeline 단계가 run 생성 시 저장한 `pipeline_failure_limit`에 도달하면 `RETRY_EXHAUSTED`로 자동 대상에서 제외한다. 기본 제한은 3이며 `--pipeline-failure-limit`으로 1~100 사이에서 설정한다. Job 전체는 PostgreSQL advisory lock으로 단일 coordinator 실행만 허용한다. 상세 정책은 `daily-binance-candle-automation_ko.md`를 기준으로 한다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-daily-pipeline --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET"
```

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
설정한 `statuses`에 해당하고 재시도 조건을 만족하는 `market_data_file` row를 `limit`만큼 조회해 파일 단위로 처리한다.

해당 기간의 데이터를 적재하기 전에는 `ensureCandlePartitionsJob`으로 필요한 월별 `kline_candle` 파티션을 먼저 준비한다. ingestion은 파일 import 중 파티션을 생성하지 않으므로, 멀티 프로세스 worker끼리 파티션 DDL에서 충돌하지 않는다.

`statuses`를 지정하지 않으면 기본값은 `DISCOVERED,FAILED`다. `FAILED` 중에서는 재시도 시각이 지났고
최대 시도 횟수를 소진하지 않은 파일만 선점한다. 특정 상태만 처리하려면 `--statuses`를 명시한다.

파일 하나의 처리 흐름:

```text
1. ZIP 다운로드
2. market_data_file DOWNLOADED 기록
3. CSV 파싱
4. 같은 open time의 완전히 동일한 행은 하나로 축약하고 경고 이력 기록
5. 정렬된 원본의 interval 공백은 경고 이력으로 기록
6. JDBC batch upsert
7. 성공 시 IMPORTED, 실패 시 FAILED 기록
```

중복 행의 값이 하나라도 다르면 데이터 충돌로 보고 파일을 실패 처리한다. 완전히 동일한 행만
안전하게 축약하며, 원본 행 수와 축약 후 적재 행 수는 `market_data_file`에 각각 보존한다.
Binance 공식 원본이 interval 경계에 맞게 앞으로 건너뛴 경우에는 존재하는 캔들을 적재하고
`ingestion_warning_message`에 공백 구간과 누락 interval 수를 기록한다. 중복 제거가 0건이어도 원본 누락
경고를 저장할 수 있다. 중복을 제거했다면 경고는 필수이며, 빈 문자열이나 공백만 있는 경고는 허용하지 않는다.
역순이거나 interval 경계에
맞지 않는 open time은 계속 파일 실패로 처리한다. 파생봉은 완전한 source bucket만 생성하고,
Feature는 공백을 가로지르는 window를 저장하지 않는다.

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

`limit`은 해당 프로세스가 전체 실행 동안 처리할 최대 파일 수이고, `claim-size`는 한 번에 선점하는 파일 수다.
기본값과 현재 권장값은 `1`이다. 현재 worker는 선점한 묶음을 한 파일씩 동기 처리하므로 `claim-size`를 크게
잡으면 뒤쪽 파일의 10분 lease가 처리 시작 전에 만료될 수 있다. 여러 프로세스는 파일 하나씩 반복 선점하며 작업을 나눈다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --limit=5000 --claim-size=1"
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
이미 저장된 기본 interval candle에서 파생 candle을 생성한다. 기본 실행은 `5m`에서 `15m`, `30m`을 만드는 분봉 집계이며, 명시 옵션으로 `1h -> 2h,4h,6h,8h,12h`와 `1d -> 3d,1w,1M,1y` 집계도 처리할 수 있다.

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --start-month=2017-01 --end-month=2026-05"
```

집계 결과는 `kline_candle` primary key 기준으로 멱등 upsert된다. 분·시간·3일봉은 완성된 묶음만 저장한다. 예를 들어 `15m`은 `5m` candle 3개가 모두 있을 때만 만들고, `30m`은 `5m` candle 6개가 모두 있을 때만 만든다.

일봉 집계는 별도 bucket 정책을 사용한다. `3d`는 각 symbol의 최초 `1d` open time을 기준으로 3개씩 묶고, `1w`는 UTC 월요일 00:00 기준으로 묶는다.

`1M`은 UTC 매월 1일, `1y`는 UTC 1월 1일 기준이다. 주·월·년봉은 완료 일봉이 하나라도 있으면 저장하고 매번 해당 기간 전체를 다시 집계한다. `is_complete=true`는 모든 일봉이 있는 경우에만 설정하며 검색 feature 생성은 완성봉만 사용한다. 기존 데이터 보충과 DB 적용 정책은 [주·월·년봉 집계](calendar-candle-backfill_ko.md)를 따른다.

### generateChartWindowFeaturesJob
검색엔진 서버가 사용할 `fixed_window` 과거 chart window embedding을 사전 생성한다. 입력 candle은 `kline_candle`이고, 출력은 window size별 `chart_window_feature_fixed_*` 테이블이다.

이 job은 V7 pgvector feature table과 V8 fixed table rename migration이 적용된 뒤 실행할 수 있다. PostgreSQL 서버에 pgvector가 설치되어 있지 않으면 V7 migration의 `create extension vector` 단계에서 실패한다.

V12는 `chart_window_feature_multi_scale` 저장 스키마를 추가한다. raw window 48/72/96/120/144를 embedding resolution 96의 vector(384)로 저장하고, interval + raw window size leaf partition별 L2 HNSW index를 사용한다. multi-scale batch generation은 아직 구현하지 않았으므로 현재 job은 계속 `fixed_window` 전용이다.

로컬 검증:

```text
PostgreSQL 18.3 + pgvector 0.8.3
BTCUSDT / SPOT,USD_M_FUTURES / 1h / window_size 12 / 2024-01
368 rows generated
```

기본 대상:

```text
intervals: 5m,15m,30m,1h,4h,1d,3d,1w
window-sizes: 12,24,48,72,96,120,144
feature-version: chart-window-v1
worker-count: CPU 절반, 최대 4, 최소 1
```

`5m`, `15m`, `30m` embedding은 `BTCUSDT`, `ETHUSDT`의 `SPOT`, `USD_M_FUTURES`만 생성하며 window size는 144 이하로 제한한다. 인접 open time이 interval duration과 다른 누락 candle window는 저장하지 않는다. `168`, `192`, `216`, `240`은 기본 실행에 포함하지 않고 `1d`, `3d`, `1w`와 window size를 명시한 경우에만 생성한다.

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

일봉 이상 확장 window 별도 실행:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=1d,3d,1w --window-sizes=168,192,216,240 --start-month=2017-01 --end-month=2026-05"
```

같은 `market_symbol_id + interval_code + window_start_time + feature_version`은 upsert되므로 재실행해도 멱등적으로 동작한다.

이 job은 기본적으로 symbol 단위 병렬 처리를 수행한다. 전체 대상 symbol을 먼저 조회한 뒤 bounded worker thread들이 symbol 목록에서 다음 작업을 하나씩 가져간다. worker 하나는 선택한 symbol의 모든 interval/window_size를 순차 처리하며, 요청 기간이 길어도 캔들과 계산 결과는 내부적으로 UTC 월 단위로 제한한다. 별도 queue/status 테이블은 사용하지 않으므로, 같은 범위의 job을 여러 프로세스로 동시에 실행하는 방식은 기본 운영 방식으로 보지 않는다.

`worker-count`는 동시에 처리할 symbol task 수다. 값을 명시하지 않으면 DB connection pool과 HNSW index upsert 부하를 고려해 `CPU 절반, 최대 4, 최소 1`로 결정한다. Feature 교체는 한 종목·UTC 월의 모든 interval/window_size를 한 transaction으로 commit한다. 묶음 저장을 끈 일일 실행은 저장할 Feature가 있는 종목당 한 번 commit한다. 기본 일일 경로는 아래 벡터 저장 설정에 따라 여러 종목을 묶어 commit한다. 긴 독립 생성 요청은 월별로 나누어 메모리와 rollback 범위를 제한한다. 실패한 월의 모든 삭제·삽입은 함께 rollback되며 같은 범위를 재실행해 복구한다.

`BINANCE_FEATURE_WRITE_CONCURRENCY`(기본 8, 허용 1~64)는 한 배치 프로세스 내 벡터 저장 동시성만 제한한다. 캔들 조회·벡터 계산을 마친 뒤 슬롯을 기다리고, 슬롯을 얻은 뒤 transaction을 시작하므로 대기 중 DB 연결을 점유하지 않는다. `daily-symbol-worker-count` 또는 `worker-count`와 독립된 설정이며 HNSW 인덱스 정의와 벡터 계산 계약은 유지한다.

재실행 시에는 symbol/interval/window_size/월별로 대상 범위·연속성·stride를 만족하는 `(window_start_time, window_end_time)` 목록을 먼저 만들고 DB 목록과 정확히 같을 때 해당 묶음을 건너뛴다. 벡터와 통계는 키 비교 이후 교체가 필요한 묶음에서만 계산한다. 누락되거나 더 남은 row가 하나라도 있으면 해당 범위를 계산 결과로 교체한다. 건너뛴 window 수는 Batch execution context의 `skippedWindowCount`에 기록한다.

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

실행 목적별로 `daily`, `recovery`, `audit`, `importing`을 구분하고 공통 적재·집계·특징 생성 기능을 재사용한다.

전체 흐름·11개 Job 연결·의존 방향은 [코드 블루프린트](code/00-blueprint_ko.md)를 따른다.
각 클래스의 책임과 소스 링크는 [일일 배치](code/01-daily_ko.md),
[월별 복구·탐색·점검](code/02-recovery-importing-audit_ko.md),
[공통 처리](code/03-shared-capabilities_ko.md)에 정리한다.

## 저장 정책
- 과거 candle 적재는 row 단위 JPA 저장을 피하고 JDBC batch upsert를 사용한다.
- `kline_candle`은 `market_symbol_id + interval_code + open_time` primary key로 멱등성을 보장한다.
- `kline_candle`은 `open_time` 기준 월별 range partition table이다.
- 필요한 월별 파티션은 ingestion worker 실행 전에 `ensureCandlePartitionsJob`으로 준비한다.
- 파생 interval은 `aggregateKlineCandlesJob`으로 기본 interval에서 생성한다. 기본 데이터가 있으면 파생 interval을 다시 다른 파생 interval의 재료로 사용하지 않는다.
- 다운로드한 ZIP은 DB에 저장하지 않으며 캔들 적재 commit 후 로컬 파일도 삭제한다. DB에는 source URL, checksum, 파일 크기, status, 원본·적재·축약 row count와 ingestion warning을 저장한다.

## 현재 구현 한계
- `ingestPendingKlineJob`은 `statuses`로 처리할 파일 상태를 선택할 수 있다. 기본값은 `DISCOVERED,FAILED`이며,
  재시도 가능한 `FAILED`만 자동 선점한다.
- 실패 파일 재시도는 별도 Job이 아니라 `--statuses=FAILED` 방식으로 처리한다.
- `symbols=ALL`은 `SPOT`, `USD_M_FUTURES`만 지원한다. `COIN_M_FUTURES`는 아직 없다.
- `intervals=TARGET`은 지원하며 배치 수집 대상인 `5m,1h,1d`로 해석한다. Binance 전체 interval을 뜻하는 `intervals=ALL`은 사용하지 않는다.
- ZIP 내부 CSV row를 Spring Batch row chunk로 streaming 처리하지는 않는다. 현재는 파일 단위 처리 안에서 CSV를 파싱하고 JDBC batch upsert한다.
- 월별 `ingestPendingKlineJob`은 여러 JVM 프로세스와 DB claim으로 병렬화한다. 일별 `runDailyMarketDataPipelineJob`은 한 JVM 안의 고정 크기 worker pool로 서로 다른 심볼을 병렬 처리한다. 기본값은 4이며 `daily-symbol-worker-count`로 조정한다.
- `aggregateKlineCandlesJob`은 저장된 기본 interval에서 파생 interval을 만든다. 현재 `5m -> 15m,30m`, `1h -> 2h,4h,6h,8h,12h`, `1d -> 3d,1w,1M,1y` 집계를 지원한다.

## 다음 개선
1. `COIN_M_FUTURES symbols=ALL` 지원
2. 필요 시 ZIP 내부 CSV row 단위 chunk 처리로 import step 개선

## 벡터 저장 설정

일일 배치는 묶음 저장을 기본 사용하며 저장 동시성은 8이다. 별도 배포 환경변수가 없어도 활성화된다. `BINANCE_FEATURE_GROUPED_INSERTS=false`를 지정하면 기존 종목별 동기 저장으로 복귀한다. 독립 기능 생성·월별 요청은 기존 종목/UTC 월 단위 저장을 유지한다.

- `BINANCE_FEATURE_GROUPED_INSERTS` (기본 `true`): 일일 실행에서 최대 128개 종목을 모아 테이블·봉 주기별 INSERT를 최대 100행씩 묶는다. 수집·계산 워커 외에 별도 저장 워커를 사용하며 저장 상한 `BINANCE_FEATURE_WRITE_CONCURRENCY`는 같은 JVM의 일반 저장과 모든 묶음 세션이 공유한다. 큐는 저장 동시성 × 128 × 2개 요청으로 제한된다. 종목 완료와 실행 요약은 실제 커밋 이후에 기록된다. 묶음 실패 시 포함된 종목은 실패 상태로 재시도한다.
- `BINANCE_FEATURE_SKIP_EMPTY_DELETES` (기본 `false`, 비활성 유지): 기존 키 조회에서 비어 있던 범위의 DELETE를 생략한다. 기존 데이터가 있는 범위는 종전 삭제·교체 경로를 유지한다. 이번 검증은 다른 작성자가 없는 개발 DB 일일 실행 범위다.

두 HNSW 인덱스의 파라미터와 벡터 계산식·차원·검색 버전은 변경하지 않는다. WAL 압축은 운영 기본 설정을 추가하지 않고 벤치마크 연결의 JDBC `options`로만 선택한다. 측정과 검증 결과는 [저장 옵션 비교](vector-write-options-report_ko.md)에 있다.

배포 전 코드 검수와 V2 마이그레이션 분리, 활성화 설정은 [코드 검수](vector-write-code-review_ko.md)를 참조한다.

관리자 종목 상세는 [벡터 생성·저장 시간](feature-stage-monitoring_ko.md)을 제공한다.
