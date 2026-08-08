# 마켓 데이터 수집 작업 방향

## 목적
Binance 과거 차트 데이터를 대규모로 수집하기 위한 현재 작업 방향을 정리한다.

이 문서는 구현 상세보다 우선순위와 운영 방식을 정리한다. 세부 스키마와 candle 정책은 `DOCS/ko/market` 문서를 따르고, batch 구현 상세는 `DOCS/ko/batch/binance-market-data-ingestion_ko.md`를 따른다.

## 현재 결정 사항
- WebSocket 기반 실시간 수집은 후순위로 둔다.
- 우선 ZIP 기반 과거 데이터 backfill을 구현한다.
- 과거 대량 데이터는 `monthly` ZIP을 우선 사용한다.
- `daily` ZIP은 최근 구간, 누락 구간, 월 마감 전 데이터 보정용으로 나중에 별도 job으로 구현한다.
- 전체 과거 데이터를 `daily` ZIP만으로 받는 방식은 파일 수가 너무 많으므로 피한다.
- 사용자가 매번 기간을 지정하지 않아도 되게 만든다.
- 내부적으로는 Binance ZIP 파일 단위에 맞춰 월별 또는 일별 수집 계획을 생성한다.
- `market_data_file`을 수집 계획과 작업 큐로 사용한다.
- 멀티 프로세스 ingestion 전에는 별도 단일 프로세스 partition job으로 `kline_candle` 월별 파티션을 미리 준비한다.

## 저장 대상 interval
초기 저장 대상 interval은 아래로 고정한다.

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w
```

최소 분봉은 `5m`이다. `1m`은 현재 저장 대상이 아니다.

추후 interval 추가 가능성이 있으므로 interval은 `kline_interval` 기준 테이블로 관리한다.

배치 backfill에서 `intervals=TARGET`은 현재 아래 interval만 의미한다.

```text
5m, 1h, 1d
```

백엔드 스키마는 다른 interval도 지원하지만, 배치 수집 대상은 의도적으로 줄이고 나머지 interval은 기본 데이터에서 집계하는 방향으로 둔다.

파생 interval 생성 정책은 아래를 따른다.

```text
5m -> 15m, 30m
1h -> 2h, 4h, 6h, 8h, 12h
1d -> 3d, 1w
```

파생 interval은 저장된 기본 interval에서 직접 만든다. 예를 들어 `30m`은 `15m`에서 만들지 않고 `5m`에서 만든다.

## 데이터 저장 정책
- `kline_candle`은 `open_time` 기준 월별 파티션 테이블이다.
- 각 월별 파티션에는 모든 market type, symbol, interval 데이터가 함께 저장된다.
- candle 식별자는 아래 조합이다.

```text
market_symbol_id + interval_code + open_time
```

- `kline_candle`에는 별도 bigint surrogate id를 두지 않는다.
- `market_data_file`은 `market_symbol_id`를 참조하고, ZIP 파일 단위 수집 상태를 기록한다.

## 현재 구현 상태
### Candle Aggregation
첫 파생 candle job은 `aggregateKlineCandlesJob`으로 구현되어 있으며 CLI에서는 `--job=aggregate-candles`로 실행한다.

기본 작업:

```text
5m -> 15m,30m
```

명시 옵션으로 아래 집계도 처리할 수 있다.

```text
1h -> 2h,4h,6h,8h,12h
1d -> 3d,1w
```

완성된 묶음만 저장하고 `kline_candle`에 upsert하므로 같은 범위를 다시 실행해도 멱등적으로 동작한다.

### 단건 ZIP 수집
특정 `market_type + symbol + interval + period_type + period_start` ZIP 하나를 다운로드하고 `kline_candle`에 upsert하는 흐름은 구현되어 있다.

이 흐름은 현재 `ingestSingleKlineFileJob`으로 분리되어 있으며, CLI에서는 `--job=ingest-one`으로 실행한다.

### Monthly Discovery
`market_types + symbols + intervals`를 입력하면 Binance monthly kline directory listing을 읽고, 존재하는 ZIP 파일 목록을 `market_data_file`에 `DISCOVERED` 상태로 생성한다.

이 흐름은 `discoverMonthlyKlineJob`으로 분리되어 있으며, CLI에서는 `--job=discover-monthly`로 실행한다.

예상 실행 형태:

```text
--job=discover-monthly
--market-type=SPOT
--symbols=BTCUSDT,ETHUSDT
--intervals=5m,1h
```

대상 universe도 자동으로 해석할 수 있다.

```text
--job=discover-monthly
--market-types=SPOT,USD_M_FUTURES
--symbols=ALL
--quote-assets=USDT
--intervals=TARGET
```

- `symbols=ALL`은 Binance `exchangeInfo`에서 현재 거래 가능한 심볼을 가져온다.
- `quote-assets`는 가져온 심볼을 quote asset 기준으로 필터링하며 기본값은 `USDT`다.
- `intervals=TARGET`은 배치 수집 대상인 `5m,1h,1d`를 의미한다.
- `max-symbols`는 대량 실행 전 작은 검증 실행에 사용할 수 있는 안전 제한이다.
- 자동 `symbols=ALL`은 현재 `SPOT`, `USD_M_FUTURES`를 지원한다. `COIN_M_FUTURES`는 추후 확장 대상이다.

### Pending Ingestion
`market_data_file.status = DISCOVERED`인 수집 계획을 `limit`만큼 가져와 실제로 다운로드, 파싱, upsert한다.

멀티 프로세스 ingestion 전에는 필요한 기간에 대해 `ensure-candle-partitions`를 먼저 실행한다. import worker는 파일 적재 중 파티션을 생성하지 않는다.

이 흐름은 `ingestPendingKlineJob`으로 분리되어 있으며, CLI에서는 `--job=ingest-pending`으로 실행한다.

예상 실행 형태:

```text
--job=ingest-pending
--limit=100
```

현재 pending 조회는 `market-types`, `symbols`, `quote-assets`, `intervals`, `statuses`로 범위를 좁힐 수 있다. `statuses` 기본값은 `DISCOVERED`이며, 실패 파일 재시도는 별도 Job을 만들지 않고 `--statuses=FAILED`로 처리한다.

`ingest-pending`은 `FOR UPDATE SKIP LOCKED` 기반 claim을 사용하므로, 같은 명령어를 여러 프로세스에서 동시에 실행해도 서로 다른 `market_data_file` row를 처리한다. 대량 수집은 `discover-monthly`로 큐를 먼저 만든 뒤 `ingest-pending` worker를 여러 개 실행하는 방식을 기본 운영 형태로 본다. `limit`은 프로세스 전체 처리 상한이고, `claim-size`는 한 번에 선점하는 묶음 크기다.

## 현재 Batch Job 구조
현재 batch는 하나의 tasklet switch가 아니라 실제 Spring Batch Job 여덟 개로 분리되어 있다.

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

각 Job은 Batch metadata에 별도 Job 이름으로 기록된다. 실행 인자는 JobParameters에 함께 기록한다.

`discoverAndIngestKlineJob`은 CLI 편의용 통합 Job이다. discovery step 후 pending ingestion step을 이어서 실행한다.

## 현재 패키지 구조
`weasel-batch`의 Binance 패키지는 아래 역할로 나뉜다.

```text
binance.job
binance.dto
binance.aggregation
binance.discovery
binance.ingestion
binance.infra
search.feature
```

`dto`에는 request/result record를 둔다. `aggregation`은 저장된 기본 candle에서 파생 candle을 만들고, `discovery`는 수집 계획 생성, `ingestion`은 ZIP import와 pending 처리, `infra`는 Binance public data HTTP 접근과 URL 생성을 담당한다. `search.feature`는 저장된 candle에서 검색엔진 서버용 chart window embedding을 생성한다.

## WebSocket 수집 위치
WebSocket 기반 실시간 수집은 현재 단계에서는 구현하지 않는다.

추후 방향:
- 최소 봉 정책에 맞춰 `5m` closed candle을 실시간 수집한다.
- 상위 interval은 내부 집계로 만들 수 있는지 검토한다.
- 정합성 보장을 위해 ZIP 기반 보정 job은 계속 유지한다.

## 운영 방식
초기 운영은 어드민 페이지보다 CLI 기반 반자동화를 우선한다.

필요한 기능:
- 수집 계획 생성
- pending 파일 제한 개수 처리
- 실패 파일 재시도
- 특정 symbol/interval 단건 재실행
- 진행률과 실패 원인 조회

어드민 페이지는 실패 관리와 운영 빈도가 커진 뒤 추가한다.

## 다음 작업
가장 가까운 다음 작업은 아래 순서다.

1. `startMonth`, `endMonth` optional filter 추가
2. `COIN_M_FUTURES symbols=ALL` 지원
3. recent daily 보정 job 추가
4. 필요 시 ZIP 내부 CSV row 단위 chunk 처리로 import 구조 개선
