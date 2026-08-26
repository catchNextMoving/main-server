# SESSION_HANDOFF

## 현재 상태
프로젝트: `catchnexttrading` / 백엔드 코드베이스: `weasel`

백엔드는 멀티모듈 구조다.

```text
weasel-api
weasel-batch
weasel-core
```

최근 백엔드 작업은 Binance 과거 kline/candle 데이터 수집 배치다.

최신 커밋:

```text
2b89964 feat: Binance 월별 캔들 discovery와 큐 기반 적재 추가
```

이 커밋은 `origin/main`에 push되어 있다.

## Binance 배치 현재 구현
월별 ZIP 기반 backfill 기본 구조는 구현되어 있다.

핵심 구조:
- `market_data_file` row 하나 = Binance ZIP 파일 하나의 작업 단위.
- monthly ZIP 목록은 Binance S3 XML listing endpoint에서 조회한다.
- 발견된 ZIP 파일은 `market_data_file`에 `DISCOVERED` 상태로 생성한다.
- pending ingestion은 `DISCOVERED` 파일을 limit만큼 가져와 다운로드, 파싱, candle upsert를 수행한다.
- 성공 시 `IMPORTED`, 실패 시 `FAILED`로 기록한다.

현재 Batch Job:

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
```

CLI alias:

```text
--job=discover-monthly
--job=ingest-pending
--job=ingest-one
--job=discover-and-ingest
```

패키지 구조:

```text
wcwdfu.weasel.batch.binance.job
wcwdfu.weasel.batch.binance.dto
wcwdfu.weasel.batch.binance.discovery
wcwdfu.weasel.batch.binance.ingestion
wcwdfu.weasel.batch.binance.infra
```

## 검증된 실행
아래 명령으로 실제 로컬 DB와 Binance public data를 사용해 검증했다.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-and-ingest --market-type=SPOT --symbols=BTCUSDT --intervals=3d --limit=1"
```

검증 결과:

```text
fileCount=105
createdFileCount=105
selectedFileCount=1
importedFileCount=1
parsedRowCount=5
affectedRowCount=5
```

import된 첫 파일:

```text
https://data.binance.vision/data/spot/monthly/klines/BTCUSDT/3d/BTCUSDT-3d-2017-08.zip
```

목록 조회는 아래 S3 XML endpoint를 사용해야 한다.

```text
https://s3-ap-northeast-1.amazonaws.com/data.binance.vision?prefix=data/spot/monthly/klines/BTCUSDT/3d/
```

`https://data.binance.vision/?prefix=...`는 브라우저용 HTML shell만 내려주므로 Java HTTP client에서 파일 목록 파싱에 사용하면 안 된다.

## 현재 V2 스키마 정책
- 시간 컬럼은 PostgreSQL `timestamptz`를 사용한다.
- Java entity에서는 `Instant`를 사용한다.
- `market_symbol`
  - `exchange + market_type + symbol` unique.
- `kline_interval`
  - 저장 허용 interval 기준 테이블.
  - 초기 interval:

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w
```

- `market_data_file`
  - `market_symbol_id`를 참조한다.
  - ZIP 파일 단위 수집 상태를 기록한다.
  - unique: `market_symbol_id + data_type + interval_code + period_type + period_start`.
- `kline_candle`
  - PK: `market_symbol_id + interval_code + open_time`.
  - 별도 bigint id는 두지 않는다.
  - `open_time` 기준 월별 range partition table.
  - `source_file_id`로 적재 원본 `market_data_file`을 참조한다.

## 남은 배치 작업
다음 우선순위는 실패 재시도와 대상 필터링이다.

1. `ingestPendingKlineJob`에 필터 추가
   - `status`
   - `symbols`
   - `intervals`
   - `startMonth`
   - `endMonth`
2. 실패 파일 재시도 흐름
   - `retryFailedKlineJob` 또는 `ingest-pending --status=FAILED` 중 결정.
3. 병렬 worker 대비
   - `FOR UPDATE SKIP LOCKED` 기반 file claim.
4. 전체 대상 확장
   - `symbols=ALL`
   - `intervals=ALL`
5. recent daily 보정 job
   - 현재 월, 최근 N일, 누락/실패 구간 보정.
6. 필요 시 ZIP 내부 CSV row 단위 chunk 처리.

## 프론트 차트 작업과 관련된 백엔드 메모
프론트 차트 화면(`/charts`)에서 사용할 market data 조회 API가 구현되어 있다.

현재 API:

```text
GET /api/v1/market/catalog
GET /api/v1/market/candles?listingId=binance-spot-btcusdt&timeframe=1h&startTime=...&endTime=...
```

`catalog`는 프론트 선택지(자산군, 거래소, 상품 유형, 심볼, 지원 timeframe)를 내려준다.

`candles`는 최신 N개 방식이 아니라 `startTime/endTime` UTC epoch seconds 구간 기준으로 조회한다. 응답 candle은 시간 오름차순이다.

지원 timeframe에는 `6h`가 포함된다.

유사도 검색 결과를 차트에 표시하려면 이후 검색 결과 구간 API도 별도로 설계해야 한다.

## 관련 문서
- `DOCS/ko/batch/market-data-ingestion-work-plan_ko.md`
- `DOCS/ko/batch/binance-market-data-ingestion_ko.md`
- `DOCS/ko/market/market-data-schema_ko.md`
- `DOCS/ko/market/kline-candle_ko.md`
- `DOCS/ko/market/front/market-data-api_ko.md`
- `DOCS/eng/batch/market-data-ingestion-work-plan.md`
- `DOCS/eng/batch/binance-market-data-ingestion.md`
- `DOCS/eng/market/market-data-schema.md`
- `DOCS/eng/market/kline-candle.md`
- `DOCS/eng/market/front/market-data-api.md`

## 검증 상태
최근 변경 후 아래 명령은 통과했다.

```text
.\gradlew.bat assemble -x test
.\gradlew.bat smallTest
```

`smallTest`는 Docker 없이 실행된다. `mediumTest`와 전체 선택자인 `test`는 실제 PostgreSQL·Redis가
필요하다. 명시된 `TEST_DB_*`를 우선 사용하고, 로컬 Gradle 실행에서는 루트 `.env`의 `DB_LOCAL_*`를
자동으로 사용한다.

실제 batch bootRun도 `BTCUSDT / 3d / limit=1` 기준 통과했다.
