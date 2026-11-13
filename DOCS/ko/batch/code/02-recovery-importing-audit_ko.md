# 월별 복구·탐색·점검 코드 지도

[전체 블루프린트](00-blueprint_ko.md) · [공통 처리](03-shared-capabilities_ko.md) · [월별 운영 순서](../monthly-binance-candle-and-feature-runbook_ko.md) · [월별 수동 요청](../monthly-recovery-frontend-integration_ko.md)

## 세 작업을 구분하기

| 목적 | 진입점 | 실제 범위 |
| --- | --- | --- |
| 특정 완료 월의 누락분과 후속 처리 복구 | HistoricalMonthRecoveryPipelineService | archive 원장 → 복구 manifest → 종목별 적재·집계·특징 |
| 파일 계획 생성과 대량 큐 소비 | BinanceMonthlyDiscoveryService / BinancePendingIngestionService | 목록 탐색 → market_data_file 등록 → 큐 선점·원본 적재 |
| 과거 하루의 누락 심볼 확인 | HistoricalDayAuditService | archive 원본 존재와 DB 1d 캔들 존재 비교 |

`importing`의 pending·단일 파일 Job은 파생봉과 특징까지 자동 생성하지 않는다. 독립 집계·특징 Job을 이어 실행하거나 이를 조정하는 일일/복구 pipeline을 사용한다. 이름이 MonthlyDiscovery여도 기간 입력에 따라 daily 파일을 탐색할 수 있다.

## 월별 복구 흐름

```mermaid
flowchart TD
  Job["Recovery Job / Step"] --> Manifest["ManifestService: 과거 원장 · 월 ZIP 확인"]
  Manifest --> Writer["ManifestWriter: 심볼 · 파일 · task 등록"]
  Writer --> Pipeline["PipelineService: task worker"]
  Pipeline --> Claim["StateService: token · lease · 재개 단계"]
  Claim --> Import["FileService + ingestion"]
  Import --> Aggregate["aggregation"]
  Aggregate --> Features["search.feature"]
  Features --> State["task 완료 · 결과 합계"]
```

현재 거래 가능한 심볼만으로 과거 월 대상을 정하지 않는다. Data Vision 원장을 사용하고 해당 월의 세 원본 ZIP을 확인한다. 기존 task가 없고 세 파일이 이미 적재됐으면 신규 task를 만들지 않는다. 기존 task가 있으면 저장된 단계에서 재개한다. 원본 불완전과 처리 실패는 별도 결과다.

Runner는 월별 복구 전용 advisory lock을 잡는다. 수동 요청 ID가 있으면 factory가 DB 요청을 변환하고 listener가 요청 생명주기를 갱신한다. 기존 수동 일일 명령으로 MONTHLY 요청 ID가 전달된 경우에도 Runner가 월별 Job으로 연결한다.

## 탐색과 pending 흐름

`BinanceMonthlyDiscoveryService`는 원본 목록을 작업 큐에 등록한다. `BinancePendingFileClaimService`는 `FOR UPDATE SKIP LOCKED`, 상태·재시도·lease 조건으로 작업을 나누고 `BinancePendingIngestionService`가 공통 적재를 반복 호출한다. 대량 작업의 파티션은 별도 준비 Job으로 먼저 만든다. `discover-and-ingest`는 탐색 Step 다음 pending Step을 연결한다.

## 점검의 보장 범위

점검은 대상일의 원본 존재와 DB **일봉 존재 여부**를 비교한다. 모든 5분봉·시간봉 개수나 특징 생성의 완전성을 검증하는 도구가 아니며, 점검 자체가 복구 적재를 수행하지도 않는다.

## 클래스별 책임

### batch.binance.audit.execution

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalDayAuditService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/execution/HistoricalDayAuditService.kt) | class · public | archive의 대상일 원본과 DB 일봉 존재를 비교해 누락 심볼을 찾는다. |
| [HistoricalDayCandlePresenceReader](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/execution/HistoricalDayCandlePresenceReader.kt) | class · public | UTC 하루의 1d 캔들이 있는 시장·심볼 집합을 SQL로 조회한다. |
| [HistoricalSymbolKey](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/execution/HistoricalSymbolKey.kt) | record · public | 시장과 심볼을 묶은 점검 비교 키다. |

### batch.binance.audit

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalDayAuditMarketResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/HistoricalDayAuditMarketResult.kt) | record · public | 시장별 원장 후보·실제 원본·DB 존재·누락 심볼을 담는다. |
| [HistoricalDayAuditRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/HistoricalDayAuditRequest.kt) | record · public | UTC 점검일과 시장·quote asset·원본 확인 설정을 검증한다. |
| [HistoricalDayAuditResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/HistoricalDayAuditResult.kt) | record · public | 시장별 점검 결과를 모으고 전체 원장·존재·누락 수를 계산한다. |

### batch.binance.audit.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalDayAuditJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/job/HistoricalDayAuditJobConfig.kt) | class · public | 과거 일별 점검 Job을 등록한다. |
| [HistoricalDayAuditStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/job/HistoricalDayAuditStepConfig.kt) | class · public | 점검 서비스를 호출하고 원장·존재·누락 지표를 기록한다. |

### batch.binance.importing.discovery

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceMonthlyDiscoveryRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/discovery/BinanceMonthlyDiscoveryRequest.kt) | record · public | 탐색 시장·종목·interval과 일별 또는 월별 기간 조건을 해석한다. |
| [BinanceMonthlyDiscoveryResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/discovery/BinanceMonthlyDiscoveryResult.kt) | record · public | 탐색·신규 등록·기존 파일 수를 반환한다. |
| [BinanceMonthlyDiscoveryService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/discovery/BinanceMonthlyDiscoveryService.kt) | class · public | 대상 심볼과 원본 목록을 찾아 market_data_file에 미등록 파일을 추가한다. |

### batch.binance.importing.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceImportJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/job/BinanceImportJobConfig.kt) | class · public | 탐색·pending·단일 ZIP·탐색 후 적재의 네 Job을 구성한다. |
| [BinanceKlineDiscoveryStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/job/BinanceKlineDiscoveryStepConfig.kt) | class · public | 탐색 서비스를 호출하고 발견·신규·기존 파일 수를 기록한다. |
| [BinanceKlineIngestionStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/job/BinanceKlineIngestionStepConfig.kt) | class · public | pending 적재와 단일 ZIP 적재 Step을 구성한다. |

### batch.binance.importing.pending

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinancePendingFileClaimService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingFileClaimService.kt) | class · public | SKIP LOCKED와 lease·재시도 조건으로 큐 파일을 선점한다. |
| [BinancePendingIngestionRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingIngestionRequest.kt) | record · public | 상태·기간·시장 필터와 limit·claim·재시도 옵션을 검증한다. |
| [BinancePendingIngestionResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingIngestionResult.kt) | record · public | 선택·적재·실패 파일과 파싱·저장 행 수를 반환한다. |
| [BinancePendingIngestionService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingIngestionService.kt) | class · public | 처리 한도까지 파일을 반복 선점하고 공통 ingestion을 호출한다. |

### batch.binance.recovery.execution

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalMonthRecoveryFileService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryFileService.kt) | class · public | task의 월별 파일 ID를 조회·선점하고 적재 결과를 합산한다. |
| [HistoricalMonthRecoveryFileSummary](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryFileSummary.kt) | record · package-private | 복구 파일의 적재·실패·행 수와 전부 적재 여부를 담는다. |
| [HistoricalMonthRecoveryPipelineService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryPipelineService.kt) | class · public | 월별 task를 병렬 처리하고 각 종목의 적재·집계·특징 단계를 재개한다. |
| [HistoricalMonthRecoveryStateService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryStateService.kt) | class · public | 복구 task token·lease, 단계 완료·실패와 최종 결과를 관리한다. |
| [HistoricalMonthRecoveryTarget](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryTarget.kt) | record · package-private | 선점한 task의 시장·심볼·월과 재개 단계 정보를 전달한다. |

### batch.binance.recovery

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalMonthRecoveryRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/HistoricalMonthRecoveryRequest.kt) | record · public | 완료된 대상 월, 시장·종목과 원본 확인·복구·특징 설정을 검증한다. |
| [HistoricalMonthRecoveryResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/HistoricalMonthRecoveryResult.kt) | record · public | 월별 원장·복구 task·적재·집계·특징 결과 수를 반환한다. |

### batch.binance.recovery.job

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalMonthRecoveryJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/HistoricalMonthRecoveryJobConfig.kt) | class · public | 월별 복구 Job과 Step·수동 요청 listener를 연결한다. |
| [HistoricalMonthRecoveryStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/HistoricalMonthRecoveryStepConfig.kt) | class · public | CLI 또는 DB 수동 요청으로 복구 서비스를 호출하고 Step 지표를 기록한다. |
| [ManualMonthlyRecoveryExecutionListener](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/ManualMonthlyRecoveryExecutionListener.kt) | class · public | 수동 월별 요청의 시작·완료·경고·실패 상태를 반영한다. |
| [ManualMonthlyRecoveryRequestFactory](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/ManualMonthlyRecoveryRequestFactory.kt) | class · public | 저장된 MONTHLY 요청을 복구 입력으로 변환한다. |

### batch.binance.recovery.manifest

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [HistoricalMonthRecoveryManifest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryManifest.kt) | record · public | 원장·소스 확인 수와 실행할 task ID 목록을 전달한다. |
| [HistoricalMonthRecoveryManifestService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryManifestService.kt) | class · public | Data Vision 월별 심볼 원장과 세 원본 ZIP 존재 여부를 확인해 복구 대상을 준비한다. |
| [HistoricalMonthRecoveryManifestWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryManifestWriter.kt) | class · public | 과거 심볼과 파일을 등록하고 심볼·월 복구 task를 생성하거나 갱신한다. |
| [HistoricalMonthRecoveryTaskRegistration](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryTaskRegistration.kt) | record · package-private | 등록된 task ID, 신규 생성 여부와 원본 불완전 여부를 전달한다. |
