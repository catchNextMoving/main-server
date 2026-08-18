# Binance Batch Handoff

## 목적
다음 세션에서 Binance 과거 캔들 배치 작업을 바로 이어가기 위한 전용 handoff다. 이 문서의 월별 backfill 기록은 유지하되, 현재 일별 자동화 상태와 정책은 `daily-binance-candle-automation_ko.md`를 최우선 기준으로 사용한다.

기존 일반 handoff 문서는 건드리지 않는다. 이 문서는 Binance batch 구현, 운영 명령어, 현재 주의점, 다음 작업만 다룬다.

## 현재 큰 방향
- Binance public data ZIP 기반으로 과거 kline/candle 데이터를 수집한다.
- 사람이 월별 날짜를 하나씩 넣는 방식이 아니라, `symbols`, `intervals`, `market-types` 조건으로 존재하는 monthly ZIP을 발견한다.
- 발견한 ZIP 하나는 `market_data_file` row 하나로 저장한다.
- `market_data_file`은 수집 계획이자 작업 큐다.
- 실제 candle row는 `kline_candle`에 저장한다.
- `kline_candle`은 `open_time` 기준 월별 파티션 테이블이다.
- 대량 적재 시에는 먼저 파티션을 단일 프로세스로 준비하고, 그 다음 ingestion worker를 여러 프로세스로 실행한다.
- 로컬 DB에는 과거 캔들 backfill과 파생 interval 집계가 진행된 상태다.
- 배포 DB로 전체 캔들 데이터를 이전하려 했으나, DB 용량 비용 문제로 현재는 보류한다.
- 배포 DB 이전 절차 문서는 `DOCS/ko/work/local-to-prod-db-migration_ko.md`에 남겨두고, 나중에 용량/비용 전략이 정해지면 다시 사용한다.

## 구현된 Job
현재 Binance batch는 Spring Batch Job 단위로 분리되어 있다.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
ensureCandlePartitionsJob
aggregateKlineCandlesJob
generateChartWindowFeaturesJob
syncBinanceSymbolCatalogJob
checkDailyKlineSourceJob
runDailyMarketDataPipelineJob
```

CLI alias:

```text
--job=discover-monthly
--job=ingest-pending
--job=ingest-one
--job=discover-and-ingest
--job=ensure-candle-partitions
--job=aggregate-candles
--job=generate-chart-window-features
--job=sync-symbols
--job=check-daily-source
--job=run-daily-pipeline
```

## 핵심 테이블
### market_symbol
전 자산군에서 공통으로 사용하는 listing 카탈로그다. 현재 Binance 배치는 이 테이블에 Binance listing을 등록하며 기존 PK/FK를 유지한다.

주요 필드:

```text
listing_id
display_name
asset_class
exchange
market_type
symbol
instrument_type
product_form
data_provider
currency
base_asset
quote_asset
status
```

현재 Binance 배치는 `crypto` 자산군으로 등록하며 `SPOT -> spot_pair/cash`, `USD_M_FUTURES -> perpetual_future/derivative`, `COIN_M_FUTURES -> futures_contract/derivative`로 분류한다. 다른 자산군 적재 배치는 별도 요구 전까지 구현하지 않는다.

`USD_M_FUTURES` 자동 discovery는 Binance `exchangeInfo`에서 `contractType=PERPETUAL`만 사용한다. 분기물/만기물인 `BTCUSDT_260626` 같은 심볼은 제외해야 한다.

### market_data_file
ZIP 파일 단위 작업 큐.

row 하나는 보통 아래 하나를 의미한다.

```text
심볼 1개 + interval 1개 + 월 1개 ZIP
```

상태:

```text
DISCOVERED
DOWNLOADED
IMPORTING
IMPORTED
FAILED
SKIPPED
```

의미:

```text
DISCOVERED : ZIP 존재를 발견했고 아직 적재 전
DOWNLOADED : ZIP 다운로드 완료, 적재 완료 전
IMPORTING  : worker가 선점해서 처리 중
IMPORTED   : 정상 적재 완료
FAILED     : 처리 실패, error_message 확인 필요
SKIPPED    : 스킵 처리용 상태
```

## 배치 수집 대상 interval
백엔드 스키마는 여러 interval을 지원하지만, 배치 backfill target은 현재 아래로 줄였다.

```text
5m, 1h, 1d
```

`intervals=TARGET`은 배치에서는 위 세 개만 의미한다.

파생 interval 정책:

```text
5m -> 15m, 30m
1h -> 2h, 4h, 6h, 8h, 12h
1d -> 3d, 1w
```

원칙:

```text
파생 interval은 저장된 base interval에서 직접 만든다.
예: 30m은 15m에서 만들지 않고 5m에서 만든다.
```

## 주요 명령어
### 파티션 미리 생성
멀티 프로세스 ingestion 전에 반드시 먼저 실행한다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --start-month=2017-01 --end-month=2026-05"
```

이미 있는 파티션은 `create table if not exists`로 스킵된다. 여러 번 실행해도 된다.

파티션은 interval별이 아니라 `open_time` 월별 기준이다. 같은 월 범위라면 `1d`, `1h`, `5m`가 같은 파티션을 쓴다.

### 현물 USDT 전체 1d discovery
```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=1d"
```

### 현물 USDT 전체 1h discovery
```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=1h"
```

### 현물 USDT 전체 5m discovery
```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=5m"
```

### pending 적재 worker
예: 현물 USDT 1h.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=1h --statuses=DISCOVERED --limit=50000 --claim-size=1"
```

예: 현물 USDT 5m.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=5m --statuses=DISCOVERED --limit=50000 --claim-size=1"
```

멀티 프로세스로 돌릴 때는 같은 명령어를 여러 터미널에서 실행한다.

`claim-size=1`은 파일 하나를 선점해 완료한 뒤 다음 파일을 가져온다는 뜻이다. 현재 기본 10분 lease에서는
동기 worker가 처리 전 대기 row를 만들지 않는 이 값이 안전하다. 여러 프로세스는 `FOR UPDATE SKIP LOCKED`로
각자 다른 파일을 하나씩 반복 선점한다.

`limit=50000`은 해당 프로세스가 이번 실행에서 처리할 최대 ZIP 파일 수다.

### FAILED 재시도
```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=1h --statuses=FAILED --limit=50000 --claim-size=1"
```

### IMPORTING lease 만료 복구
worker가 비정상 종료해 `IMPORTING`으로 남은 row는 `lease_until`이 지난 뒤 다음 `ingest-pending` 실행에서 자동 재선점한다. 활성 worker와의 중복 처리를 막기 위해 `--statuses=IMPORTING` 직접 선택은 허용하지 않는다. 기본 lease는 10분이며, 누적 최대 시도 횟수를 소진한 row는 `FAILED`로 유지한다.

### 5m에서 15m, 30m 생성
```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --start-month=2017-01 --end-month=2026-05"
```

`15m`은 `5m` 3개가 모두 있을 때만 생성한다.

`30m`은 `5m` 6개가 모두 있을 때만 생성한다.

이미 있는 candle은 primary key 기준으로 upsert된다.

## 상태 확인 SQL
### interval별 작업 상태 count
```sql
select
    f.interval_code,
    f.status,
    count(*) as file_count
from market_data_file f
join market_symbol ms on ms.id = f.market_symbol_id
where ms.exchange = 'BINANCE'
  and ms.market_type = 'SPOT'
  and ms.quote_asset = 'USDT'
  and f.interval_code in ('5m', '1h', '1d')
group by f.interval_code, f.status
order by f.interval_code, f.status;
```

### IMPORTING 남은 작업 수
```sql
select count(*) as importing_count
from market_data_file f
join market_symbol ms on ms.id = f.market_symbol_id
where ms.exchange = 'BINANCE'
  and ms.market_type = 'SPOT'
  and ms.quote_asset = 'USDT'
  and f.interval_code = '1d'
  and f.status = 'IMPORTING';
```

### IMPORTING 목록
```sql
select
    f.*,
    ms.*
from market_data_file f
join market_symbol ms on ms.id = f.market_symbol_id
where ms.exchange = 'BINANCE'
  and ms.market_type = 'SPOT'
  and ms.quote_asset = 'USDT'
  and f.interval_code = '1d'
  and f.status = 'IMPORTING'
order by f.updated_at asc, f.id asc
limit 100;
```

### 실제 candle 저장 범위 확인
```sql
select
    c.interval_code,
    min(c.open_time) as first_open_time,
    max(c.open_time) as last_open_time,
    count(*) as candle_count
from kline_candle c
join market_symbol ms on ms.id = c.market_symbol_id
where ms.exchange = 'BINANCE'
  and ms.market_type = 'SPOT'
  and ms.symbol = 'BTCUSDT'
  and c.interval_code in ('5m', '1h', '1d')
group by c.interval_code
order by c.interval_code;
```

## 멀티 프로세스 동작
`ingest-pending`은 `FOR UPDATE SKIP LOCKED` 기반 claim을 사용한다.

동시에 여러 프로세스가 실행되면:

```text
1. 각 프로세스가 조건에 맞는 row를 claim-size만큼 조회
2. 이미 다른 프로세스가 lock 잡은 row는 SKIP
3. claim한 row를 IMPORTING으로 변경 후 commit
4. 각 프로세스가 자기 row를 다운로드/파싱/upsert
5. 성공하면 IMPORTED, 실패하면 FAILED
6. 다시 다음 묶음을 claim
```

이 구조로 중복 처리를 방지한다.

worker가 `IMPORTING`으로 바꾼 직후 죽더라도 lease 만료 후 다른 worker가 자동 재선점한다. optimistic lock version과 claim token으로 이전 worker의 뒤늦은 결과가 새 worker의 상태를 덮어쓰지 못하게 한다.

## 파티션 deadlock 대응
예전 구조는 import 중 `CREATE TABLE ... PARTITION OF ...`를 실행했다.

멀티 프로세스 ingestion에서는 여러 worker가 같은 월 파티션을 동시에 만들려고 하면서 PostgreSQL deadlock이 발생할 수 있다.

현재 구조:

```text
1. ensure-candle-partitions job으로 월별 파티션을 먼저 생성
2. ingest worker에서는 파티션 DDL을 실행하지 않음
3. worker는 insert/upsert만 수행
```

## 프론트 차트 관련 주의점
현재 프론트는 candle 초기 조회 시:

```text
endTime = 현재 시각
startTime = 현재 시각 - timeframeStepSeconds[timeframe] * limit
```

기본 `limit=180` 기준:

```text
1d  = 최근 180일
1h  = 최근 180시간, 약 7.5일
5m  = 최근 900분, 약 15시간
```

monthly ZIP 기반 수집만 끝난 상태에서는 최신 며칠/몇 시간 데이터가 없을 수 있다. 이 경우 `1d`는 그려지는데 `1h`, `5m`는 빈 배열이 될 수 있다.

이건 배치 적재 실패가 아니라 API/프론트 조회 방식 문제일 가능성이 크다.

추천 해결:

```text
백엔드 candles API에 latest N개 조회 방식 추가
```

예:

```text
/api/v1/market/candles?listingId=...&timeframe=5m&limit=180
```

백엔드는 현재 시각 기준이 아니라 DB에 저장된 가장 최신 candle 기준으로 N개를 반환한다.

## 현재 검증된 내용
- `gradlew test`로 API·batch·core 전체 테스트와 V35까지의 Flyway 적용 성공.
- PostgreSQL `EXPLAIN ANALYZE`에서 현재 lifecycle과 날짜별 lifecycle event의 `ALL`/type 필터가
  전용 인덱스를 사용하는 것을 확인.
- `assemble -x test` 성공.
- `ensure-candle-partitions --start-month=2020-01 --end-month=2020-02` 실행 성공.
- `aggregate-candles` 테스트:

```text
SPOT BTCUSDT 2020-01
5m -> 15m affectedRows=2976
5m -> 30m affectedRows=1488
```
- `3d`, `1w` 집계는 Binance public ZIP 샘플과 대조했다.
  - `3d`는 심볼별 최초 `1d` open time 기준으로 3개씩 묶는다.
  - `1w`는 UTC 월요일 00:00, 즉 한국시간 월요일 09:00 기준이다.
  - BTCUSDT, ETHUSDT, BNBUSDT, ADAUSDT, SOLUSDT, XRPUSDT, DOGEUSDT, DOTUSDT, AVAXUSDT, LINKUSDT의 2024-01 구간에서 `3d`, `1w` 모두 mismatch 0건을 확인했다.

## 남은 작업 후보
우선순위 높은 순서:

1. 백엔드 candles API에 latest-limit 조회 추가
2. smoke 완료 후 남은 실패 주입·단계 재개·중복 실행 방어 E2E 검증
3. 구현된 일별 어드민 조회 화면에 배치 실행과 `STALE`·`RETRY_EXHAUSTED` 수동 재개 기능 추가
4. 서버 준비 후 systemd timer, 단일 실행 보장, 로그·알림 구성
5. 현재 심볼 run 경로에서 쓰지 않는 날짜 run의 legacy 단계별 집계 시각·도메인 메서드를 별도 전진 migration으로 정리할지 검토
6. `COIN_M_FUTURES symbols=ALL` 지원
7. 배포 DB 용량/비용 전략 재검토 후 로컬 과거 캔들 이전 재개

## 작업 시 주의
- 마이그레이션 스크립트는 사용자가 명시하지 않는 한 건드리지 않는다.
- 일별 자동화 migration은 V17~V19로 통합됐고 기존 로컬 DB의 구형 V20~V26 이력도 백업 후 제거했다.
  이후 전진 migration은 V35까지 적용되어 있으므로 다음 신규 migration은 V36을 사용한다.
- API supported interval 목록과 batch target interval 목록은 다르다.
- batch target은 `5m,1h,1d`이고, API/schema는 더 많은 interval을 지원한다.
- 기존 일반 handoff 문서는 건드리지 않는다.
- 배포 DB로 전체 캔들 데이터를 옮기는 작업은 현재 보류 상태다.
