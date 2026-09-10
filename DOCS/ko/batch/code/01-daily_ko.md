# 일일 배치 코드 지도

[전체 블루프린트](00-blueprint_ko.md) · [공통 처리](03-shared-capabilities_ko.md) · [운영 정책](../daily-binance-candle-automation_ko.md) · [어드민 계약](../daily-binance-batch-admin_ko.md)

## 자동 실행을 따라 읽기

```mermaid
flowchart TD
  Step["DailyBinancePipelineStepConfig"] --> Plan["CoordinatorPlanner: 처리 날짜 선택"]
  Step --> Catalog["CatalogSynchronizationService: 관측 · 저장"]
  Step --> Coordinator["CoordinatorService: 계획된 날짜 순회"]
  Coordinator --> Pipeline["PipelineService: 하루 처리"]
  Pipeline --> Source["SourceReadinessService: manifest · 공개 확인"]
  Pipeline --> Executor["SymbolPipelineExecutor: 준비된 종목 병렬 실행"]
  Executor --> Import["ingestion"]
  Import --> Aggregate["aggregation"]
  Aggregate --> Feature["search.feature"]
  Feature --> Summary["종목 완료 → run 합계 갱신"]
```

1. `DailyBatchExecutionListener`가 실제 Job 실행 이력을 연다.
2. 준비 Step이 같은 scope의 기준일과 재시도 가능한 과거 날짜를 계획하고 실행 대상 snapshot을 저장한다. 처리할 날짜가 없으면 카탈로그 동기화를 생략한다.
3. 카탈로그 관측 후 저장 서비스가 종목 변경·기준일 manifest·생명주기 이벤트를 함께 저장한다.
4. coordinator가 계획된 날짜를 순서대로 pipeline에 전달한다. 날짜별 pipeline이 manifest를 확보하고 원본 ZIP·CHECKSUM을 확인한다.
5. 준비된 종목에 필요한 파티션을 보장한 뒤 worker가 `INGESTING → AGGREGATING → GENERATING_FEATURES`를 순차 처리한다. 종목끼리는 병렬이며 완료 단계는 재개 시 건너뛴다.
6. 파일·종목 결과를 run에 합산하고 대상일 및 Job 실행 이력을 종료한다.

## 수동 실행의 차이

`ManualDailyBatchRequestFactory`는 DB에 저장된 날짜·시장·종목을 사용한다. 수동 Step은 그 하루를 직접 coordinator에 전달하므로 자동 planner의 과거 backlog 탐색과 카탈로그 준비 Step을 거치지 않는다. 이후 원본 준비 확인과 종목 pipeline은 공유한다.

`--job=run-daily-pipeline --target-day=...`는 여전히 자동 경로이므로 지정 날짜만 처리한다는 의미가 아니다. 하루만 실행하는 수동 API·CLI 계약은 위 어드민 문서를 따른다.

## 상태를 어디에서 보는가

| 상태 단위 | 소유 클래스 | 저장 대상 |
| --- | --- | --- |
| Job 실행·선택된 날짜 snapshot | DailyBatchExecutionAuditService | daily_market_data_batch_execution / target |
| 날짜·scope의 합계 | DailyMarketDataRunStateService | daily_market_data_run |
| 종목의 단계·실행 token·lease | DailyMarketDataSymbolRunStateService | daily_market_data_symbol_run |
| 원본 공개 확인 | DailyKlineSourceCheckWriter | daily_market_data_expected_file 및 종목/run |
| 실제 파일 적재 | DailyMarketDataFileService + 공통 ingestion | market_data_file |

다운로드·집계·특징 계산 전체를 한 트랜잭션으로 묶지 않는다. pipeline은 트랜잭션을 중단하고 상태·파일·저장 서비스의 경계를 사용한다. 한 종목 실패는 다른 종목을 막지 않는다. Job의 `COMPLETED`·종료 코드 0과 모든 종목 데이터의 완전한 적재는 별도 판단이다.

## 클래스별 책임

### batch.binance.daily.coordination

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [DailyBatchExecutionAuditService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/coordination/DailyBatchExecutionAuditService.java) | class · public | 실제 실행과 대상일 snapshot의 시작·완료·소요 시간을 저장한다. |
| [DailyMarketDataCoordinatorPlanner](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/coordination/DailyMarketDataCoordinatorPlanner.java) | class · public | 같은 scope의 기준일과 재시도 가능한 과거 run을 실행 시각·개수 제한에 맞춰 고른다. |
| [DailyMarketDataCoordinatorService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/coordination/DailyMarketDataCoordinatorService.java) | class · public | 계획된 날짜를 순서대로 처리하며 대상일 감사 기록과 결과 합계를 갱신한다. |

### batch.binance.daily

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [DailyMarketDataCoordinatorRequest](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataCoordinatorRequest.java) | record · public | 일일 pipeline 입력과 한 실행에서 다룰 날짜 수 제한을 묶는다. |
| [DailyMarketDataCoordinatorResult](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataCoordinatorResult.java) | record · public | 여러 날짜의 결과를 합산해 Step 관측 지표로 제공한다. |
| [DailyMarketDataPipelineRequest](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataPipelineRequest.java) | record · public | 원본 준비·적재·집계·특징 설정을 묶고 날짜·종목별 하위 요청을 만든다. |
| [DailyMarketDataPipelineResult](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataPipelineResult.java) | record · public | 날짜 run의 상태와 종목·파일·캔들·특징 처리 수를 반환한다. |

### batch.binance.daily.execution

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [DailyMarketDataFileService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataFileService.java) | class · public | 기대 파일을 적재 큐에 연결하고 파일을 선점하며 적재 결과를 요약한다. |
| [DailyMarketDataPipelineService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataPipelineService.java) | class · public | 하루의 준비된 종목에 적재 → 집계 → 특징 생성을 실행하고 단계 재개·실패 격리를 조정한다. |
| [DailyMarketDataRunStateService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataRunStateService.java) | class · public | 종목 결과를 합산해 날짜 run 상태와 반환 결과를 갱신한다. |
| [DailyMarketDataSymbolRunStateService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataSymbolRunStateService.java) | class · public | 종목별 실행 token·lease를 선점하고 단계 완료·실패를 저장한다. |
| [DailyPipelineFiles](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyPipelineFiles.java) | record · package-private | 종목 처리에 연결된 market_data_file ID 목록을 전달한다. |
| [DailyPipelineFileSummary](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyPipelineFileSummary.java) | record · package-private | 파일 완료·실패·행 수를 합산하고 기대 파일의 전부 적재 여부를 판정한다. |
| [DailySymbolPipelineExecutor](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailySymbolPipelineExecutor.java) | class · public | 재사용하는 제한된 worker pool로 종목 작업을 병렬 처리하고 종료 시 정리한다. |
| [DailySymbolPipelineTarget](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailySymbolPipelineTarget.java) | record · package-private | worker가 처리할 종목 run과 시장·심볼 식별 정보를 담는다. |

### batch.binance.daily.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [DailyBatchExecutionListener](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/DailyBatchExecutionListener.java) | class · public | 자동 일일 Job의 시작·종료를 실행 감사 이력에 기록한다. |
| [DailyBinancePipelineStepConfig](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/DailyBinancePipelineStepConfig.java) | class · public | 자동 실행의 날짜 계획·카탈로그 준비 Step과 날짜별 처리 Step을 구성한다. |
| [DailyMarketDataJobConfig](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/DailyMarketDataJobConfig.java) | class · public | 자동 일일 Job과 수동 일일 Job의 Step·listener를 연결한다. |
| [ManualDailyBatchExecutionListener](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/ManualDailyBatchExecutionListener.java) | class · public | 수동 일일 실행 감사와 요청 상태를 Job 결과에 맞춰 동기화한다. |
| [ManualDailyBatchRequestFactory](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/ManualDailyBatchRequestFactory.java) | class · public | DAILY 요청인지 확인하고 DB 요청을 하루짜리 coordinator 입력으로 변환한다. |
| [ManualDailyBinancePipelineStepConfig](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/ManualDailyBinancePipelineStepConfig.java) | class · public | 저장된 수동 요청의 하루를 직접 실행하고 지표를 기록하며 완료 종목이 없으면 실패시킨다. |

### batch.binance.daily.preparation

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [DailyKlineSourceCheckRequest](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceCheckRequest.java) | record · public | 대상일·시장·종목·interval·재확인 정책과 scope key를 정의한다. |
| [DailyKlineSourceCheckResult](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceCheckResult.java) | record · public | 준비 상태, 파일 공개·누락·조회 오류 수와 확인 정보를 전달한다. |
| [DailyKlineSourceCheckWriter](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceCheckWriter.java) | class · public | 공개·누락·조회 오류와 다음 확인 시각을 저장하고 종목·날짜 준비 상태를 집계한다. |
| [DailyKlineSourceManifestService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceManifestService.java) | class · public | 날짜와 scope의 최초 기대 종목·파일을 고정하고 기존 manifest를 재사용한다. |
| [DailyKlineSourceReadinessService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceReadinessService.java) | class · public | 확인 가능한 파일의 ZIP·CHECKSUM 공개 여부를 병렬 조회하고 결과 저장을 조정한다. |
| [DailySymbolCatalogPersistenceService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolCatalogPersistenceService.java) | class · public | 카탈로그 갱신·run manifest·UTC 대상일 생명주기 이벤트를 하나의 트랜잭션으로 묶는다. |
| [DailySymbolCatalogSynchronizationService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolCatalogSynchronizationService.java) | class · public | 거래소 관측을 수행한 뒤 일일 카탈로그 저장 서비스에 전달한다. |
| [DailySymbolLifecycleEventRecorder](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolLifecycleEventRecorder.java) | class · public | 카탈로그 변경 후보를 해당 UTC 일별 run의 이벤트로 저장한다. |
| [DailySymbolSelectionMode](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolSelectionMode.java) | enum · public | 자동 대상, 수동 명시 심볼, 수동 전체 카탈로그 선택을 구분한다. |
