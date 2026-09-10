# 월별 Binance 캔들 적재 및 임베딩 생성 Runbook

코드 흐름과 클래스 역할은 [월별 복구·탐색·점검 코드 지도](code/02-recovery-importing-audit_ko.md)를 참고한다.

이 문서는 새 월의 Binance 캔들 데이터를 추가한 뒤 파생봉과 chart window 임베딩까지 생성하는 운영 절차다.
예시는 PowerShell 기준이다. 실행 전 `TARGET_MONTH`만 추가하려는 월로 바꾼다.

## 과거 누락분 복구와 일반 월 적재 구분

어드민 백오피스에서는 `POST /api/v1/admin/batch/binance/historical-recovery/manual-requests`로 같은 복구
Job을 실행할 수 있다. [프론트 연동 계약](monthly-recovery-frontend-integration_ko.md)에 요청과 상태 조회를 정리한다.

이 문서 아래의 6단계 명령은 신규 월을 단계별로 적재하거나 개별 단계를 운영자가 직접 제어할 때 사용한다.
과거 월의 누락 심볼을 Data Vision 원장과 비교해 원본 적재부터 파생봉·Feature까지 한 번에 복구할 때는
다음 one-shot Job을 우선 사용한다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-historical-month-recovery --target-month=2023-07 --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --worker-count=2 --source-check-worker-count=16"
```

`symbols`를 생략하면 해당 시장의 전체 과거 심볼을 검사한다. 심볼별 상태는
`historical_month_recovery_task`에 저장되어 실패가 다른 심볼로 전파되지 않으며, 재실행은 최초 미완료
단계부터 이어진다. 실행과 step 결과는 공통 어드민 `/job-executions`에서, 대상 월의 현재 복구 집계는
실행 상세의 `historicalRecovery`에서 확인한다. 운영 교차 점검은
`binance-market-data-ingestion_ko.md`의 월별 복구 결과 SQL을 사용한다.

```powershell
$TARGET_MONTH="2026-06"
$NEXT_MONTH="2026-07"
```

## 전체 순서

```text
1. kline_candle 월 파티션 준비
2. Binance 월별 ZIP 발견 및 DB 큐 등록
3. DB 큐에 등록된 기본 캔들 ZIP 다운로드/적재
4. 기본 캔들에서 파생봉 생성
5. chart window 임베딩 생성
6. 상태 점검
```

```
1. 캔들파티션준비 (6월 데이터에는 7월1일 데이터도 포함되 있기 떄문에, 6월 진행시 다음달 파티션도 만들어놔야함)
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --target-month=2026-06"
2. 월별 기본 캔들 파일 발견
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=TARGET --target-month=2026-06"
3. 기본 캔들 적재 (멀티프로세싱)
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --target-month=2026-06 --limit=50000 --claim-size=1"
4. 파생봉 생성
4-1. 5m 파생봉 생성
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --target-month=2026-06"
4-2 1h 파생봉 생성
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=1h --target-intervals=2h,4h,6h,8h,12h --target-month=2026-06"
4-3 1d 파생봉 생성
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=1d --target-intervals=3d,1w,1M,1y --target-month=2026-06"
5. 차트 윈도우 임베딩 생성(멀티스레딩)
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --target-month=2026-06"
6.

```


## 1. 캔들 파티션 준비

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --target-month=$TARGET_MONTH"
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --target-month=$NEXT_MONTH"
```

역할:

```text
kline_candle 월별 range partition을 준비한다.
캔들 적재 전에 먼저 실행해야 한다.
같은 명령을 여러 번 실행해도 이미 존재하는 파티션은 중복 생성되지 않는다.
월간 ZIP의 마지막 구간이 다음 달 파티션에 걸릴 수 있으므로 대상 월과 다음 달 파티션을 함께 준비한다.
```

주의:

```text
이 Job은 이미 존재하는 파티션의 boundary를 수정하지 않는다.
현재 DB의 기존 파티션 규칙은 KST 월 경계다. 새 파티션도 같은 경계로 만들어야 한다.
```

## 2. 월별 기본 캔들 파일 발견

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=TARGET --target-month=$TARGET_MONTH"
```

역할:

```text
Binance public data에서 해당 월의 monthly kline ZIP 파일을 찾는다.
찾은 파일을 market_data_file 큐에 DISCOVERED 상태로 등록한다.
```

`intervals=TARGET` 의미:

```text
5m,1h,1d 기본 캔들만 대상으로 한다.
15m,30m,2h,4h,6h,8h,12h,3d,1w,1M,1y는 이후 파생봉 생성 단계에서 만든다.
```

## market_data_file 작업 상태

```text
DISCOVERED : discover 단계에서 ZIP 존재를 확인했고 아직 적재 전인 상태
DOWNLOADED : ZIP 다운로드를 완료했고 DB 적재 완료 전인 중간 상태
IMPORTING  : worker가 claim해서 적재 처리 중인 상태
IMPORTED   : ZIP 파싱과 kline_candle upsert가 정상 완료된 상태
FAILED     : 다운로드, 파싱, upsert 중 실패한 상태. error_message 확인 후 재시도한다.
SKIPPED    : 스킵 처리용 상태. 일반 월별 캔들 적재 흐름에서는 보통 사용하지 않는다.
```

운영 기준:

```text
일반 병렬 적재는 statuses=DISCOVERED만 사용한다.
FAILED는 원인을 조치한 뒤 statuses=FAILED로 재시도한다.
IMPORTING은 직접 status로 선택하지 않는다. lease가 만료되면 다음 ingest-pending 실행이 자동 재선점한다.
```

## 3. 기본 캔들 적재

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --target-month=$TARGET_MONTH --limit=50000 --claim-size=1"
```

역할:

```text
market_data_file 큐의 DISCOVERED 파일을 claim한다.
Binance ZIP 파일을 다운로드한다.
CSV를 파싱해서 kline_candle에 upsert한다.
성공하면 market_data_file 상태를 IMPORTED로 바꾼다.
실패하면 FAILED로 남긴다.
```

멀티프로세싱:

```text
이 명령은 여러 터미널/프로세스에서 동시에 실행해도 된다.
단, 일반 병렬 적재에서는 statuses=DISCOVERED만 사용한다.
```

`IMPORTING` lease 복구:

```text
활성 worker와 중복 적재하지 않도록 statuses=IMPORTING 직접 선택은 금지한다.
비정상 종료로 남은 row는 기본 10분 lease 만료 후 다음 worker가 자동 재선점한다.
claim token과 optimistic lock version이 이전 worker의 뒤늦은 상태 덮어쓰기를 막는다.
```

FAILED 재시도:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=FAILED --target-month=$TARGET_MONTH --limit=50000 --claim-size=1"
```

## 4. 파생봉 생성

파생봉 생성은 queue/claim 구조가 아니므로 같은 범위를 여러 프로세스에서 동시에 실행하지 않는다.

### 4-1. 5m 기반 파생봉

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --target-month=$TARGET_MONTH"
```

역할:

```text
5m 기본 캔들에서 15m,30m 파생봉을 생성한다.
완성된 bucket만 upsert한다.
```

### 4-2. 1h 기반 파생봉

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=1h --target-intervals=2h,4h,6h,8h,12h --target-month=$TARGET_MONTH"
```

역할:

```text
1h 기본 캔들에서 2h,4h,6h,8h,12h 파생봉을 생성한다.
```

### 4-3. 1d 기반 파생봉

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=1d --target-intervals=3d,1w,1M,1y --target-month=$TARGET_MONTH"
```

역할:

```text
1d 기본 캔들에서 3d,1w,1M,1y 파생봉을 생성한다. 주·월·년봉은 해당 기간에 존재하는 완료 일봉까지 반영하며, 검색 feature는 완성된 봉만 사용한다.
3d는 symbol별 첫 1d open_time 기준 bucket을 사용한다.
1w는 UTC Monday 00:00 기준 bucket을 사용한다.
```

## 5. Chart window 임베딩 생성

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --target-month=$TARGET_MONTH"
```

역할:

```text
검색엔진 서버가 사용할 fixed-window chart embedding을 생성한다.
출력 대상은 window size별 chart_window_feature_fixed_* 테이블이다.
V12의 chart_window_feature_multi_scale 저장 스키마는 별도로 존재하지만 multi-scale batch generation은 아직 이 Job에 연결하지 않는다.
```

기본 대상:

```text
intervals: 5m,15m,30m,1h,4h,1d,3d,1w
window-sizes: 12,24,48,72,96,120,144
feature-version: chart-window-v1
```

stride는 window size 12에서 4, 24에서 8, 48 이상에서 12다.

`5m`, `15m`, `30m`은 `BTCUSDT`, `ETHUSDT`의 `SPOT`, `USD_M_FUTURES`만 생성하고 window size는 144 이하로 제한한다. 단기봉은 먼저 BTCUSDT/ETHUSDT 5m 원본 적재와 15m/30m 집계가 완료되어 있어야 한다.

`168`, `192`, `216`, `240`은 기본 실행에 포함하지 않는다. `1d`, `3d`, `1w`에 대해 별도로 생성할 때만 다음처럼 명시한다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --target-month=$TARGET_MONTH --intervals=1d,3d,1w --window-sizes=168,192,216,240"
```

증분 생성 보정:

```text
target-month로 지정한 월만 단순히 읽지 않는다.
월 경계에서 누락이 생기지 않도록 내부적으로 앞뒤 계산 문맥에 필요한 캔들까지 읽는다.
실제 upsert는 target month와 겹치는 window만 수행한다.
window_start_time은 symbol/interval의 첫 캔들을 anchor로 한 stride grid에 맞는 값만 생성한다.
여러 달을 한 번에 요청해도 내부에서는 UTC 월 단위로 캔들을 읽어 메모리 사용량을 제한한다.
재실행 시 시작/종료 시각 목록이 정확히 같은 묶음만 건너뛰고, 다르면 해당 월 범위를 교체한다.
```

멀티스레딩:

```text
이 Job은 한 프로세스 안에서 symbol 단위 worker thread를 사용한다.
기본 worker-count는 CPU 절반, 최대 4, 최소 1이다.
같은 범위를 여러 프로세스에서 동시에 실행하는 방식은 기본 운영 방식으로 보지 않는다.
```

worker 수를 명시하려면:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --target-month=$TARGET_MONTH --worker-count=4"
```

## 6. 점검 SQL

아래 SQL은 PostgreSQL에서 직접 실행한다. `:target_month_start`, `:target_month_end`는 UTC 기준 월 시작/다음 월 시작으로 치환한다.

예:

```text
target_month_start = 2026-06-01 00:00:00+00
target_month_end   = 2026-07-01 00:00:00+00
```

### 6-1. 기본 파일 큐 상태

```sql
select
    ms.market_type,
    f.interval_code,
    f.status,
    count(*) as file_count
from market_data_file f
join market_symbol ms on ms.id = f.market_symbol_id
where f.period_type = 'MONTHLY'
  and f.period_start >= date '2026-06-01'
  and f.period_start < date '2026-07-01'
  and ms.exchange = 'BINANCE'
  and ms.market_type in ('SPOT', 'USD_M_FUTURES')
  and ms.quote_asset = 'USDT'
group by ms.market_type, f.interval_code, f.status
order by ms.market_type, f.interval_code, f.status;
```

정상 기준:

```text
FAILED = 0
DISCOVERED = 0
IMPORTING = 0
대상 파일은 IMPORTED 상태
```

### 6-2. 캔들 row 존재 확인

```sql
select
    ms.market_type,
    k.interval_code,
    count(*) as candle_count,
    min(k.open_time) as min_open_time,
    max(k.open_time) as max_open_time
from kline_candle k
join market_symbol ms on ms.id = k.market_symbol_id
where k.open_time >= timestamp with time zone '2026-06-01 00:00:00+00'
  and k.open_time < timestamp with time zone '2026-07-01 00:00:00+00'
  and ms.exchange = 'BINANCE'
  and ms.market_type in ('SPOT', 'USD_M_FUTURES')
  and ms.quote_asset = 'USDT'
group by ms.market_type, k.interval_code
order by ms.market_type, k.interval_code;
```

확인 대상:

```text
기본 캔들: 5m,1h,1d
파생봉: 15m,30m,2h,4h,6h,8h,12h,3d,1w,1M,1y
```

### 6-3. 임베딩 row 존재 확인

```sql
select 'fixed_12' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_12
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
union all
select 'fixed_24' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_24
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
union all
select 'fixed_48' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_48
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
union all
select 'fixed_72' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_72
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
union all
select 'fixed_96' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_96
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
union all
select 'fixed_120' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_120
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
union all
select 'fixed_144' as feature_table, interval_code, count(*) as row_count
from chart_window_feature_fixed_144
where feature_version = 'chart-window-v1'
  and window_end_time > timestamp with time zone '2026-06-01 00:00:00+00'
  and window_start_time < timestamp with time zone '2026-07-01 00:00:00+00'
group by interval_code
order by feature_table, interval_code;
```

## 운영 메모

```text
daily ZIP 공개 시각은 고정값으로 가정하지 않는다. 일별 자동화는 기대 파일 중 하나가 발견된 뒤에만 4시간 간격 확인 횟수를 계산한다.
일별 실행의 3회 경고·6회 STALE·run에 저장된 pipeline 실패 제한 도달 시 RETRY_EXHAUSTED·심볼별 독립 처리 정책은 daily-binance-candle-automation_ko.md를 따른다. pipeline 실패 제한의 기본값은 3이다.
월별 ZIP은 Binance public data에 target month 파일이 올라온 뒤 실행한다.
SPOT + USD_M_FUTURES 일별 처리는 시장 전체를 기다리지 않고 준비된 심볼부터 진행한다.
```
