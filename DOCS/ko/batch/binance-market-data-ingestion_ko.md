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

`market_data_file`은 수집 계획이자 작업 큐 역할을 한다. 동일 파일은 `market_symbol_id + data_type + interval_code + period_type + period_start` unique key로 중복 생성하지 않는다.

## 현재 Job 구조
Binance kline 수집은 Spring Batch Job 네 개로 분리되어 있다.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
```

기존 CLI 인자는 유지한다.

```text
--job=discover-monthly  -> discoverMonthlyKlineJob
--job=ingest-pending    -> ingestPendingKlineJob
--job=ingest-one        -> ingestSingleKlineFileJob
--job=discover-and-ingest -> discoverAndIngestKlineJob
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

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=3d"
```

`quote-assets`를 생략하면 기본값은 `USDT`다.

`intervals=TARGET`은 `kline_interval.enabled=true`인 interval 전체를 의미한다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=TARGET"
```

대량 discovery 전에는 `--max-symbols=1` 같은 제한으로 exchangeInfo와 listing 경로를 먼저 검증할 수 있다.

### ingestPendingKlineJob
`market_data_file.status = DISCOVERED`인 row를 `limit`만큼 조회해 파일 단위로 처리한다.

파일 하나의 처리 흐름:

```text
1. ZIP 다운로드
2. market_data_file DOWNLOADED 기록
3. CSV 파싱
4. 필요한 kline_candle 월별 파티션 생성
5. JDBC batch upsert
6. 성공 시 IMPORTED, 실패 시 FAILED 기록
```

예시:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --limit=100"
```

초기 구현은 단일 worker 기준이다. 병렬 worker 처리는 나중에 `FOR UPDATE SKIP LOCKED` 기반 claim 방식으로 확장한다.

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

주의: 현재 `ingestPendingKlineStep`은 전체 `DISCOVERED` queue에서 오래된 순서로 가져온다. 다른 pending 파일이 이미 쌓여 있다면 방금 발견한 파일보다 먼저 처리될 수 있다.

## 패키지 구조
`weasel-batch`의 Binance 배치 코드는 역할별로 나눈다.

```text
wcwdfu.weasel.batch.binance.job
  Spring Batch Job/Step 설정, 실행 Runner, CLI property helper

wcwdfu.weasel.batch.binance.dto
  Job request/result record, discovery 결과 record

wcwdfu.weasel.batch.binance.discovery
  Binance monthly ZIP discovery 로직

wcwdfu.weasel.batch.binance.ingestion
  ZIP import, pending queue 처리, CSV parsing, candle upsert, partition 생성

wcwdfu.weasel.batch.binance.infra
  Binance public data URL 생성, directory listing HTTP client, ZIP downloader, exchangeInfo client
```

## 저장 정책
- 과거 candle 적재는 row 단위 JPA 저장을 피하고 JDBC batch upsert를 사용한다.
- `kline_candle`은 `market_symbol_id + interval_code + open_time` primary key로 멱등성을 보장한다.
- `kline_candle`은 `open_time` 기준 월별 range partition table이다.
- batch insert 전에 필요한 월별 파티션을 생성한다.
- 다운로드한 ZIP은 DB에 저장하지 않는다. DB에는 source URL, storage path, checksum, status, row count만 저장한다.

## 현재 구현 한계
- `ingestPendingKlineJob`은 현재 `DISCOVERED` 파일만 처리한다.
- 실패 파일 재시도 전용 job은 아직 없다.
- `symbols=ALL`은 `SPOT`, `USD_M_FUTURES`만 지원한다. `COIN_M_FUTURES`는 아직 없다.
- `intervals=TARGET`은 지원한다. Binance 전체 interval을 뜻하는 `intervals=ALL`은 사용하지 않는다.
- ZIP 내부 CSV row를 Spring Batch row chunk로 streaming 처리하지는 않는다. 현재는 파일 단위 처리 안에서 CSV를 파싱하고 JDBC batch upsert한다.
- 병렬 worker 중복 방지를 위한 row claim은 아직 없다.

## 다음 개선
1. `retryFailedKlineJob` 또는 `ingest-pending --status=FAILED` 형태 결정
2. `FOR UPDATE SKIP LOCKED` 기반 파일 claim 추가
3. `COIN_M_FUTURES symbols=ALL` 지원
4. `startMonth`, `endMonth` optional discovery filter 추가
5. 필요 시 ZIP 내부 CSV row 단위 chunk 처리로 import step 개선
