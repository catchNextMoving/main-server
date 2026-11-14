# 배치 코드 블루프린트

이 문서는 `weasel-batch/src/main/kotlin/wcwdfu/weasel/batch`의 코드를 읽기 위한 지도다. 실행 명령과 데이터 정책은 [배치 구현·운영 문서](../binance-market-data-ingestion_ko.md), API 응답은 [공통 어드민 계약](../common-binance-batch-admin_ko.md)을 따른다.

## 읽는 순서

1. 이 문서에서 실행 진입점과 패키지 의존 방향을 확인한다.
2. [일일 배치](01-daily_ko.md)에서 자동·수동 실행과 상태 저장을 따라간다.
3. [월별 복구·탐색·점검](02-recovery-importing-audit_ko.md)에서 서로 다른 과거 데이터 작업을 구분한다.
4. [공통 처리 기능](03-shared-capabilities_ko.md)에서 적재·집계·특징 생성과 외부 연동을 찾는다.

각 문서의 클래스 표는 최상위 Java 타입을 모두 포함한다. 클래스 이름을 누르면 소스로 이동한다. `class`·`record`·`enum`과 실제 접근 범위를 함께 표시하며, private 중첩 타입은 소유 클래스에서 확인한다.

## 전체 실행 흐름

```mermaid
flowchart TD
  Host["CLI / 외부 실행기"] --> App["WeaselBatchApplication"]
  App --> Runner["launch: Job 선택 · 잠금 · 종료 코드"]
  Runner --> Daily["daily: 일일 자동·수동 실행"]
  Runner --> Recovery["recovery: 월별 누락분 복구"]
  Runner --> Importing["importing: 원본 탐색 · 큐 적재"]
  Runner --> Audit["audit: 과거 하루 누락 점검"]
  Daily --> Ingest["ingestion: 한 ZIP 적재"]
  Recovery --> Ingest
  Importing --> Ingest
  Daily --> Aggregate["aggregation: 파생봉"]
  Recovery --> Aggregate
  Daily --> Feature["search.feature: 특징"]
  Recovery --> Feature
  Runner --> Standalone["독립 집계 · 특징 · 파티션 Job"]
  Standalone --> Aggregate
  Standalone --> Feature
  Ingest --> DB["weasel-core의 모델·저장소 / PostgreSQL"]
  Aggregate --> DB
  Feature --> DB
  Audit --> DB
```

이 그림은 주요 실행 호출을 보여준다. 모든 import나 DB 접근을 나열한 의존성 그래프는 아니다. `infra`는 원본 HTTP·다운로드·잠금을, `catalog`는 종목 관측·저장을, `partition`은 필요한 저장 파티션을 제공한다. API·엔티티·repository·Flyway migration은 각자의 기존 모듈에 있고 이 코드 문서는 배치 모듈을 대상으로 한다.

## 실행 계약

| CLI alias | Job 이름 | Step 순서 |
| --- | --- | --- |
| discover-monthly | discoverMonthlyKlineJob | discoverMonthlyKlineStep |
| ingest-pending | ingestPendingKlineJob | ingestPendingKlineStep |
| ingest-one / ingest-single | ingestSingleKlineFileJob | ingestSingleKlineFileStep |
| discover-and-ingest | discoverAndIngestKlineJob | discoverMonthlyKlineStep → ingestPendingKlineStep |
| ensure-candle-partitions | ensureCandlePartitionsJob | ensureCandlePartitionsStep |
| aggregate-candles | aggregateKlineCandlesJob | aggregateKlineCandlesStep |
| generate-chart-window-features | generateChartWindowFeaturesJob | generateChartWindowFeaturesStep |
| run-daily-pipeline | runDailyMarketDataPipelineJob | prepareDailyMarketDataPipelineStep → coordinateDailyMarketDataPipelinesStep |
| run-manual-daily-pipeline | runManualDailyMarketDataPipelineJob | runManualDailyMarketDataPipelineStep |
| audit-historical-day | auditHistoricalBinanceDayJob | auditHistoricalBinanceDayStep |
| run-historical-month-recovery | runHistoricalMonthRecoveryJob | runHistoricalMonthRecoveryStep |

패키지가 바뀌어도 이 이름·순서와 JobParameters·관측 지표 키는 운영 계약으로 유지한다. 원본 재확인 간격은 다음 실행 가능 시각을 결정하며, 배치 프로세스 자체가 예약 실행을 제공하지는 않는다.

## 책임과 변경 위치

| 변경하려는 동작 | 먼저 볼 패키지 |
| --- | --- |
| 실행 명령·Job 선택·프로세스 종료 | `binance.launch` |
| 자동 실행의 날짜 선택·backlog | `binance.daily.coordination` |
| 일일 원본 공개 확인·기대 파일 | `binance.daily.preparation` |
| 종목별 단계 재개·실패·동시 처리 | `binance.daily.execution` |
| 월별 복구 대상 탐색 / task 재개 | `binance.recovery.manifest` / `execution` |
| 파일 목록 탐색 / 큐 선점 | `binance.importing.discovery` / `pending` |
| CSV·중복·원본 시간 공백·DB 적재 | `binance.ingestion` |
| 파생봉 경계·집계 SQL | `binance.aggregation.execution` |
| window 정책·벡터·특징 저장 | `search.feature.generation` |
| 어드민 수동 요청 상태 | `binance.manual`, 해당 배치의 `job` |

## 의존 방향과 유지 규칙

- `daily`, `recovery`, `audit`, `importing`은 서로의 실행 흐름을 호출하지 않는다. 적재·집계·특징 생성 같은 공통 처리 기능을 재사용한다.
- 요청·결과는 소유 기능에 둔다. 공용 `dto` 패키지는 만들지 않는다.
- `job`은 Spring Batch 실행 연결, `coordination`은 날짜 조정, `execution`은 실제 처리, `preparation`·`manifest`는 대상 준비를 맡는다. 하위 처리가 호출자의 Job 설정에 의존하지 않게 한다.
- 일일 흐름은 `job → coordination → execution → preparation`, 복구 흐름은 `job → execution → manifest` 방향을 따른다. 앞 단계가 필요한 준비 기능을 직접 사용하는 것은 허용한다.
- 카탈로그 관측은 `catalog.observation`, 저장은 `catalog.persistence`가 맡고, 일일 카탈로그·manifest·생명주기 이벤트를 묶는 트랜잭션은 `daily.preparation`이 소유한다.
- `manual`은 공통 요청 상태만 관리한다. DB 요청을 일일·월별 입력으로 변환하는 factory는 해당 `job`이 소유하며 읽기 전용 트랜잭션 안에서 변환한다.
- 구현 전용 타입은 해당 처리와 함께 둔다. 다른 패키지에서도 쓰이는 record는 public일 수 있으며 아래 표가 실제 범위를 표시한다.
- [BatchPackageBoundaryTest](../../../../weasel-batch/src/test/kotlin/wcwdfu/weasel/batch/BatchPackageBoundaryTest.kt)는 선언된 import의 금지 방향을 검사한다. 런타임 호출·reflection까지 증명하는 검사는 아니다. [BatchInfrastructureConfigurationTest](../../../../weasel-batch/src/test/kotlin/wcwdfu/weasel/batch/BatchInfrastructureConfigurationTest.kt)는 11개 Job과 Step 연결을 확인한다.

## 진입점·공유 설정 클래스

### batch.binance.config

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceJobProperties](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/config/BinanceJobProperties.kt) | class · public | CLI와 binance.ingestion 접두사 설정, CSV·enum·ALL·TARGET 해석을 통일한다. |

### batch.binance.launch

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinanceJobParameterFactory](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/launch/BinanceJobParameterFactory.kt) | class · public | 공유 옵션을 JobParameters와 실행 구분 값으로 변환한다. |
| [BinanceKlineIngestionJobRunner](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/launch/BinanceKlineIngestionJobRunner.kt) | class · public | CLI alias로 Job을 선택하고 일일·월별 잠금, 수동 월별 요청 라우팅과 종료 코드를 처리한다. |

### batch.binance.manual

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [ManualBatchExecutionOutcome](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/manual/ManualBatchExecutionOutcome.kt) | class · public | Step 지표로 경고 완료 여부를 판정하고 실행 예외 메시지를 추출한다. |
| [ManualBatchRequestService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/manual/ManualBatchRequestService.kt) | class · public | 저장된 수동 요청을 조회하고 잠금 대기·시작·완료 상태를 별도 트랜잭션으로 갱신한다. |

### batch.binance.period

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BinancePeriodFilter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/period/BinancePeriodFilter.kt) | record · public | 일·월 단일 대상과 범위를 검증하고 배타적 종료 경계로 변환한다. |

### batch.config

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [BatchJsonConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/config/BatchJsonConfig.kt) | class · public | 배치에서 HTTP 응답 등을 읽는 Jackson ObjectMapper를 등록한다. |

### batch

| 클래스·소스 | 종류·접근 범위 | 책임 |
| --- | --- | --- |
| [WeaselBatchApplication](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/WeaselBatchApplication.kt) | class · public | Spring 컨텍스트와 JDBC Batch 저장소를 구성하고 Job 종료 코드를 반환한다. |

## 문서 유지 기준

클래스를 추가·이동·삭제하면 해당 코드 지도 표와 소스 링크를 한·영 문서에서 함께 갱신한다. Job 연결이 바뀌면 실행 계약 표와 컨텍스트 테스트를 함께 확인한다. 운영 명령·API·DB 정책은 각 기준 문서에 두고 이곳에는 호출 관계와 코드 소유권을 기록한다.
