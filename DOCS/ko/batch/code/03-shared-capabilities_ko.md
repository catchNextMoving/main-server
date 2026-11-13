# 공통 처리 기능 코드 지도

[전체 블루프린트](00-blueprint_ko.md) · [일일 배치](01-daily_ko.md) · [월별·탐색·점검](02-recovery-importing-audit_ko.md)

## 데이터가 만들어지는 순서

```mermaid
flowchart LR
  ZIP["공식 ZIP + CHECKSUM"] --> Download["infra.download: SHA-256"]
  Download --> Parse["ingestion.parsing"]
  Parse --> Validate["ingestion.validation"]
  Validate --> Persist["ingestion.persistence: candle upsert"]
  Persist --> Aggregate["aggregation: base → derived"]
  Aggregate --> Features["search.feature: complete windows"]
```

집계와 특징 생성을 호출하는 주체는 일일·월별 pipeline 또는 각각의 독립 Job이다. 단일 ZIP ingestion 서비스가 후속 두 단계를 직접 실행하는 것은 아니다.

## 책임 경계

- `ingestion`: 한 파일의 적재를 완성한다. 동일 행 중복은 축약하고, interval에 맞는 순방향 시간 공백은 경고로 보존한다. 충돌 중복·역순·잘못된 시간 범위는 실패한다. 저장 건수 확인 후 commit이 성공하면 로컬 ZIP을 정리한다.
- `aggregation`: 기본봉에서 직접 파생봉을 계산한다. 주·월·년은 UTC 달력 경계와 완성도를 저장하며, 실제 DB 파티션의 KST 월 경계와는 다른 개념이다. 상세 규칙은 [달력봉 정책](../calendar-candle-backfill_ko.md)을 따른다.
- `partition`: 필요한 월별 저장 공간을 준비한다. 일별 파생봉을 재계산할 때는 대상일 밖으로 확장되는 버킷 범위도 고려한다.
- `catalog`: 원본 관측과 종목 저장을 나눈다. 일일 실행 상태는 `daily`에서 조정한다.
- `infra`: 원본 조회·다운로드·exchangeInfo·잠금 구현이다. 원본 DTO를 소유 기능에서 받으므로 모든 공통 패키지가 서로 독립된 계층이라는 의미는 아니다.
- `search.feature`: 완성봉의 연속 window만 계산한다. 정책·계산·저장은 `generation` 안에 두고, 단일 종목 요청은 현재 worker에서 처리한다. 다종목 독립 실행은 제한된 worker를 사용하며 UTC 월 단위로 범위를 나눈다.

## 저장과 재실행

| 처리 | 저장 결과 | 재실행 기준 |
| --- | --- | --- |
| 원본 적재 | kline_candle / market_data_file | 파일 상태, source_file_id 건수, candle 키 upsert |
| 파생봉 집계 | kline_candle | 대상 버킷 재계산·upsert, is_complete 반영 |
| 특징 생성 | chart_window_feature_fixed_* | symbol/interval/window/월의 window 키 비교 후 범위 교체 |

특징 키가 정확히 같으면 계산을 건너뛰는 정책이므로, 이 검사만으로 값이 바뀐 캔들의 특징 재계산까지 보장하지는 않는다. 현재 Job은 fixed-window용이며 multi-scale 테이블의 존재가 생성 구현을 뜻하지 않는다.

## 클래스별 책임

### batch.binance.aggregation.execution

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [KlineCandleAggregationBucketPolicy](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/execution/KlineCandleAggregationBucketPolicy.kt) | enum · package-private | epoch·UTC 주/월/년·최초 일봉 기준 버킷 경계와 완성도 식을 선택한다. |
| [KlineCandleAggregationService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/execution/KlineCandleAggregationService.kt) | class · public | interval 조합을 검증하고 종목·대상봉별 집계 SQL 실행을 조정한다. |
| [KlineCandleAggregationSql](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/execution/KlineCandleAggregationSql.kt) | class · package-private | 버킷별 OHLCV·거래 횟수·완성도를 계산하는 upsert SQL을 만든다. |

### batch.binance.aggregation.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [CandleAggregationJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/job/CandleAggregationJobConfig.kt) | class · public | 독립 파생봉 집계 Job을 등록한다. |
| [CandleAggregationStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/job/CandleAggregationStepConfig.kt) | class · public | 집계 요청을 해석해 서비스를 호출하고 반영 행 수를 기록한다. |

### batch.binance.aggregation

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [KlineCandleAggregationRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/KlineCandleAggregationRequest.kt) | record · public | 시장·종목·원본/대상 interval과 집계할 기간을 정의한다. |
| [KlineCandleAggregationResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/KlineCandleAggregationResult.kt) | record · public | 집계로 반영된 캔들 행 수를 반환한다. |

### batch.binance.catalog

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceSymbolInfo](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/BinanceSymbolInfo.kt) | record · public | exchangeInfo와 적재에서 공유하는 심볼·자산·상태 정보를 담는다. |

### batch.binance.catalog.observation

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceSymbolCatalogObservation](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/observation/BinanceSymbolCatalogObservation.kt) | record · public | 시장별 관측 심볼 목록과 관측 시각을 묶는다. |
| [BinanceSymbolCatalogObservationService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/observation/BinanceSymbolCatalogObservationService.kt) | class · public | exchangeInfo를 조회하고 시장별 카탈로그 관측 결과를 만든다. |
| [BinanceSymbolCatalogSyncRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/observation/BinanceSymbolCatalogSyncRequest.kt) | record · public | 관측 시장·quote asset·연속 누락 판정 정책을 정의한다. |

### batch.binance.catalog.persistence

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceMarketSymbolResolver](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceMarketSymbolResolver.kt) | class · public | 현재 또는 과거 원본의 심볼을 DB에서 찾거나 생성한다. |
| [BinanceSymbolCatalogSyncResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceSymbolCatalogSyncResult.kt) | record · public | 카탈로그 변경 건수와 생명주기 후보를 합산한다. |
| [BinanceSymbolCatalogWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceSymbolCatalogWriter.kt) | class · public | 심볼 상태·관측 누락·상태 이력을 저장하고 생명주기 후보를 반환한다. |
| [BinanceSymbolLifecycleEventCandidate](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceSymbolLifecycleEventCandidate.kt) | record · public | 일일 이벤트로 기록할 카탈로그 변경 정보다. |

### batch.binance.infra.archive

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceHistoricalArchiveClient](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinanceHistoricalArchiveClient.kt) | class · public | 과거 monthly 심볼 원장을 페이지 순회하고 일·월 ZIP 객체 존재를 확인한다. |
| [BinanceKlineFile](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinanceKlineFile.kt) | record · public | 탐색한 원본 파일의 기간과 URL을 전달한다. |
| [BinanceKlineFileAvailability](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinanceKlineFileAvailability.kt) | record · public | ZIP과 CHECKSUM 존재 여부 및 둘 다 준비됐는지 표현한다. |
| [BinancePublicDataClient](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinancePublicDataClient.kt) | class · public | 일·월 파일 목록을 조회하고 daily ZIP·CHECKSUM 준비 여부를 확인한다. |
| [BinancePublicDataUrlBuilder](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinancePublicDataUrlBuilder.kt) | class · public | 시장·기간·심볼·interval에 맞는 목록·ZIP URL을 만든다. |

### batch.binance.infra.download

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceDownloadedFileCleanupService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/download/BinanceDownloadedFileCleanupService.kt) | class · public | DB commit 이후 다운로드 파일을 정리하도록 등록한다. |
| [BinanceZipDownloader](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/download/BinanceZipDownloader.kt) | class · public | ZIP·CHECKSUM을 받아 SHA-256을 검증하고 임시 파일을 확정 경로로 옮긴다. |
| [DownloadedBinanceFile](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/download/DownloadedBinanceFile.kt) | record · public | 다운로드 경로·크기·checksum 등 검증된 파일 정보를 담는다. |

### batch.binance.infra.exchange

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceExchangeInfoClient](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/exchange/BinanceExchangeInfoClient.kt) | class · public | 거래소 심볼 응답을 파싱하고 시장·quote asset·무기한 계약 조건으로 필터링한다. |

### batch.binance.infra.lock

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceBatchAdvisoryLocks](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/lock/BinanceBatchAdvisoryLocks.kt) | class · public | 자동·수동 일일 실행과 월별 복구가 공유할 잠금 키를 정의한다. |
| [PostgresSessionAdvisoryLockManager](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/lock/PostgresSessionAdvisoryLockManager.kt) | class · public | 전용 DB 연결의 session advisory lock을 획득·해제하고 연결을 정리한다. |

### batch.binance.ingestion

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceKlineIngestionRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/BinanceKlineIngestionRequest.kt) | record · public | 단일 시장·심볼·interval·DAILY 또는 MONTHLY 파일을 식별한다. |
| [BinanceKlineIngestionResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/BinanceKlineIngestionResult.kt) | record · public | 원본 URL과 파싱·DB 반영 행 수를 반환한다. |
| [BinanceKlineIngestionService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/BinanceKlineIngestionService.kt) | class · public | 다운로드·파싱·검증·저장·건수 확인·파일 상태·commit 후 정리를 조정한다. |

### batch.binance.ingestion.parsing

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceKlineZipParser](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/parsing/BinanceKlineZipParser.kt) | class · public | ZIP CSV를 읽고 timestamp 단위를 판별해 캔들로 변환한다. |
| [ParsedKlineCandle](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/parsing/ParsedKlineCandle.kt) | record · public | 파싱된 시각·OHLCV·거래 횟수 등 한 원본 캔들의 필드를 담는다. |

### batch.binance.ingestion.persistence

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceKlineCandleWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/persistence/BinanceKlineCandleWriter.kt) | class · public | 캔들을 JDBC batch upsert하고 source_file_id와 UTC 기간 기준 저장 건수를 조회한다. |

### batch.binance.ingestion.validation

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceKlineCandleValidator](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/validation/BinanceKlineCandleValidator.kt) | class · public | 기간·시각·중복 충돌을 검증하고 동일 중복을 축약하며 정렬된 시간 공백을 기록한다. |
| [BinanceKlineContinuityGap](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/validation/BinanceKlineContinuityGap.kt) | record · public | 누락 구간 시작·끝과 빠진 interval 개수를 나타낸다. |
| [BinanceKlineValidationResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/validation/BinanceKlineValidationResult.kt) | record · public | 검증 후 캔들, 중복 제거 정보와 연속성 공백을 전달한다. |

### batch.binance.partition.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [CandlePartitionJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/job/CandlePartitionJobConfig.kt) | class · public | 독립 파티션 준비 Job을 등록한다. |
| [CandlePartitionStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/job/CandlePartitionStepConfig.kt) | class · public | 월 범위를 해석하고 파티션 준비 결과를 기록한다. |

### batch.binance.partition

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [KlineCandlePartitionEnsureRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/KlineCandlePartitionEnsureRequest.kt) | record · public | 파티션을 준비할 시작·종료 월을 해석한다. |
| [KlineCandlePartitionEnsureResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/KlineCandlePartitionEnsureResult.kt) | record · public | 준비한 월 범위와 개수를 반환한다. |
| [KlineCandlePartitionManager](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/KlineCandlePartitionManager.kt) | class · public | KST 월 파티션과 일별 파생봉이 걸치는 기간의 파티션을 멱등 준비한다. |

### batch.search.feature

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [ChartWindowFeatureGenerationRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/ChartWindowFeatureGenerationRequest.kt) | record · public | 시장·종목·interval·window·버전·UTC 범위를 해석하고 검증한다. |
| [ChartWindowFeatureGenerationResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/ChartWindowFeatureGenerationResult.kt) | record · public | 처리 종목과 생성·반영·건너뛴 특징 수를 반환한다. |

### batch.search.feature.generation

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [ChartWindowFeatureCalculator](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureCalculator.kt) | class · package-private | window 캔들에서 벡터와 형태·변동성·거래량 요약을 계산한다. |
| [ChartWindowFeatureCandle](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureCandle.kt) | record · package-private | 특징 계산에 필요한 입력 캔들 값을 담는다. |
| [ChartWindowFeatureGenerationService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureGenerationService.kt) | class · public | 완성봉을 조회해 연속 window를 만들고 종목·UTC 월별 계산과 저장을 조정한다. |
| [ChartWindowFeaturePolicy](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeaturePolicy.kt) | class · public | 지원 interval·심볼·window 크기·stride와 대상 테이블 정책을 정의한다. |
| [ChartWindowFeatureRow](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureRow.kt) | record · package-private | 저장할 window 식별자·벡터·요약 지표를 담는다. |
| [ChartWindowFeatureSymbol](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureSymbol.kt) | record · package-private | 특징 대상의 심볼 ID·시장·심볼 정보를 담는다. |
| [ChartWindowFeatureTargetRange](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureTargetRange.kt) | record · package-private | window 포함 여부를 판단할 UTC 시작·종료 경계를 담는다. |
| [ChartWindowFeatureKey](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureKey.kt) | record · package-private | 비싼 벡터 계산 전 기존 구간과 비교하는 시작·종료 시각 키다. |
| [ChartWindowFeatureWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureWriter.kt) | class · package-private | 기존 window 키를 비교하고 해당 범위 특징을 트랜잭션으로 교체한다. |
| [ChartWindowFeatureReplacement](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureReplacement.kt) | record · package-private | 한 범위의 삭제 조건과 계산 완료된 저장 행을 보관한다. |
| [ChartWindowFeatureSymbolWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureSymbolWriter.kt) | class · package-private | 한 종목·UTC 월의 모든 변경 범위를 한 트랜잭션에서 저장한다. |
| [ChartWindowFeatureWriteCoordinator](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureWriteCoordinator.kt) | class · package-private | 일반 저장과 모든 묶음 세션에 공통 JVM 저장 상한을 적용하며 트랜잭션 전 슬롯을 획득하고 완료·실패 후 반환한다. |
| [ChartWindowFeatureBulkWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureBulkWriter.kt) | class · package-private | 일일 기본 저장 경로에서 여러 종목의 범위를 한 트랜잭션에서 삭제하고 테이블별 INSERT를 최대 100행씩 묶는다. |
| [ChartWindowFeatureBatchSession](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureBatchSession.kt) | class · public | 일일 실행별 유한 큐와 저장 워커를 소유하며 커밋 이후에만 각 종목 결과를 완료한다. |
| [ChartWindowFeatureWriteResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureWriteResult.kt) | record · package-private | 요청별 영향 행 수와 저장 대기·저장 나노초를 전달한다. |

### batch.search.feature.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [ChartWindowFeatureJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/job/ChartWindowFeatureJobConfig.kt) | class · public | 독립 fixed-window 특징 생성 Job을 등록한다. |
| [ChartWindowFeatureStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/job/ChartWindowFeatureStepConfig.kt) | class · public | 특징 생성 요청을 해석하고 서비스 결과를 Step 지표로 저장한다. |

### batch.jdbc

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [JdbcBatchResults](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/jdbc/JdbcBatchResults.kt) | class · public | pgJDBC 재작성 배치의 SUCCESS_NO_INFO를 포함해 단일 행 upsert 성공 건수를 집계한다. |
