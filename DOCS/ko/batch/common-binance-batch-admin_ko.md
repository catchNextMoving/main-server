# Binance 공통 배치 어드민 조회 계약

Job·Step 연결과 배치 내부 클래스는 [코드 블루프린트](code/00-blueprint_ko.md)를 참고한다.

## 목적

기본 경로는 `/api/v1/admin/batch/binance`다. 기존 Google OAuth 세션과 `UserRole.ADMIN` 검증을
사용한다. 공통 실행 API는 특정 파이프라인 테이블이 아니라 Spring Batch metadata를 기준으로 하므로,
등록된 모든 Job과 이후 추가될 Job의 실행 자체를 같은 형태로 조회한다.

Spring Batch metadata 테이블과 sequence는 Flyway가 관리한다. API 서버와 batch 서버는 같은 DB를
사용해야 하며 batch 서버의 자동 schema 초기화는 사용하지 않는다. Spring Boot 4 / Spring Batch 6의
기본 메모리형 repository를 사용하지 않도록 batch 애플리케이션은 JDBC JobRepository를 명시한다.

## 공통 실행 API

월별 누락분의 어드민 실행 요청은 `POST /historical-recovery/manual-requests`를 사용한다.
요청/상태/프론트 연결은 [월별 복구 연동 계약](monthly-recovery-frontend-integration_ko.md)을 참고한다.

- `GET /job-executions?executedOn=&jobName=&status=&page=1&size=20`
- `GET /job-executions/current`
- `GET /job-executions/{executionId}`

`executedOn`은 Spring Batch의 시작 시각을 `Asia/Seoul` 실행일로 해석한다. `status`는 Spring Batch
상태인 `COMPLETED`, `STARTING`, `STARTED`, `STOPPING`, `STOPPED`, `FAILED`, `ABANDONED`,
`UNKNOWN`을 지원한다. 현재 실행 API는 `STARTING`, `STARTED`, `STOPPING` 전체를 최신순 배열로
반환하므로 서로 다른 lock 범위의 Job이 동시에 실행돼도 하나가 가려지지 않는다.

목록 item의 주요 필드는 다음과 같다.

- `executionId`, `jobName`: Spring Batch 실행 ID와 실제 Job 이름
- `jobType`, `category`: 프론트 표시 분류. 미등록 신규 Job도 `OTHER`로 실행 자체는 노출된다.
- `triggerType`: `AUTOMATIC` 또는 `MANUAL`. 신규 실행부터 JobParameters에 명시적으로 저장한다.
- `status`: Spring Batch 원본 상태
- `effectiveStatus`: 내부 격리 실패가 있으면 `COMPLETED_WITH_WARNINGS`, 아니면 원본 상태
- `metricsAvailable`: 모든 step의 공개 메트릭을 정상적으로 읽었는지 여부
- `metricsErrorCode`: 메트릭을 읽지 못하면 `EXECUTION_CONTEXT_UNREADABLE`, 정상일 때는 `null`
- `stepCount`, `completedStepCount`, `currentStepName`: 단계 진행 정보
- `readCount`, `writeCount`, `filterCount`, `skipCount`: 모든 step의 Spring Batch 기본 처리량 합계
- `metrics`: 모든 step의 공개 운영 메트릭을 이름별로 합산한 값. tasklet Job의 실제 처리량은 이 필드를 사용한다.
- `parameters`: 시장·심볼·interval·대상일/월 등 공개 허용된 JobParameters만 포함
- `exitCode`, `exitMessage`: Job 종료 결과. 별도 종료 메시지가 없을 때 경고 없는 정상 종료의
  `exitMessage`는 `성공하였습니다.`, `effectiveStatus=COMPLETED_WITH_WARNINGS`이면
  `실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.`이다. 각 step도 자신의 경고 메트릭에
  같은 기준을 적용한다. `status`와 `exitCode`는 Spring Batch 원본 값을 유지한다.
  실패 메시지는 가장 깊은 원인 또는 첫 오류 줄에서 패키지명과 stack frame을 제거한 최대 300자 요약이다.
  원본 stack trace는 Spring Batch metadata와 서버 로그에 보존하며 API로 반환하지 않는다. 오류 메시지는
  일반 텍스트로 렌더링한다.

`readCount`, `writeCount`, `filterCount`, `skipCount`는 각각 Spring Batch `ItemReader`가 반환한 item,
`ItemWriter`에 전달한 item, `ItemProcessor`가 `null`로 제외한 item, skip 정책으로 건너뛴 item 수다.
일일 파이프라인처럼 내부 서비스가 심볼을 병렬 처리하는 tasklet step은 이 chunk 구성요소를 사용하지 않으므로
정상적으로 0이다. 캔들·Feature 처리량으로 해석하지 않으며 목록의 `metrics`, 상세의 `steps[].metrics`,
일일 Job의 `dailyExecution`을 사용한다.

`effectiveStatus=COMPLETED_WITH_WARNINGS`는 Job 자체는 정상 종료했지만 step context의 경고 메트릭이
0보다 큰 경우다. 경고에는 대기·STALE·실패·재시도 소진 run/심볼, 미완료 심볼, 실패 파일·task,
소스 미완료 task가 포함된다. 심볼 실패 격리 정책 때문에 Job `status`만 보고 운영 성공으로 판단하지
않도록 두 상태를 함께 제공한다.

상세 응답의 `steps`는 단계별 시각, 처리량, 같은 기준으로 요약된 exit 결과와 공개 허용된 내부 `metrics`를 제공한다. 각 step도
`metricsAvailable`, `metricsErrorCode`를 가진다. execution context를 읽지 못한 경우 실행 자체와 Spring Batch
원본 상태는 그대로 반환하고, 해당 메트릭만 빈 객체로 반환한다. execution context 원문과 공개 목록에 없는
parameter는 반환하지 않는다.

자동·수동 일일 coordinator step은 실행 당시의 run, 심볼 상태, 기대·적재·실패 파일, 원본 캔들,
파생봉, Feature 처리량을 공개 메트릭으로 기록한다. 목록 `metrics`는 step 메트릭의 실행 단위 합계이고,
`dailyExecution`은 연결된 일일 실행과 대상일의 현재 snapshot이다.

Job 이름·분류, 공개 parameter와 metric, 경고 metric은 `weasel-core`의
`BinanceBatchObservationContract`를 batch 기록과 API 해석이 함께 사용한다. 새 Job이나 metric을 추가할 때
양쪽 문자열 계약이 어긋나지 않도록 이 공통 계약을 먼저 갱신한다.

Spring Batch metadata의 시각 컬럼은 timezone 없는 timestamp이며 UTC로 기록하고 해석한다.
배치 JVM은 UTC 기준으로 metadata를 기록해야 하며, API는 JVM 기본 시간대와 무관하게 UTC `Instant`로
변환해 반환한다. 한국 시간 표시는 프론트에서 처리한다. 서버나 컨테이너 전체를 KST로 변경할 필요는 없다.
`executedOn`의 한국 날짜 시작과 다음 날 시작을 UTC로 변환해 시작 이상·끝 미만으로 조회한다.
예를 들어 `2026-09-05`는 `2026-09-04 15:00 UTC` 이상, `2026-09-05 15:00 UTC` 미만이다.
캔들 대상일과 캔들 시각도 기존처럼 UTC를 사용한다.

## 도메인 상세 연결

공통 실행 상세는 Job 종류에 따라 다음 보조 결과를 함께 반환한다.

- `dailyExecution`: 자동·수동 일일 Job이면 기존 실행 snapshot과 target 목록을 반환한다. 다른 Job은 `null`이다.
- `historicalRecovery`: 월별 누락 복구 Job이면 `historical_month_recovery_task`의 대상 월 현재 집계를
  반환한다. 다른 Job은 `null`이다.

월별 복구의 `historicalRecovery.scope`는 `CURRENT_TARGET_MONTH_STATE`다. task는 심볼·월별 재개 가능한
현재 상태이므로 과거 execution 시점의 불변 snapshot이 아니다. 실행 당시의 결과 카운트는 해당 상세의
`steps[].metrics`를 사용하고, 현재 재개·복구 상태는 `historicalRecovery`를 사용한다.

실패 심볼과 원인은 다음 API로 내려가서 확인한다.

- `GET /historical-recovery/tasks?targetMonth=2018-02&status=FAILED&marketType=SPOT&query=BCC&page=1&size=50`
- `GET /historical-recovery/tasks/{taskId}`

목록 필터는 DB 페이지 조회에 먼저 적용한다. 각 task는 원본 파일/캔들/파생봉/Feature 처리량,
`pipelineAttemptCount`, 단계별 완료 시각, `failureStage`, `errorMessage`를 반환한다.

## 현재 Job 분류

```text
discoverMonthlyKlineJob                -> MONTHLY_DISCOVERY / INGESTION
ingestPendingKlineJob                  -> PENDING_INGESTION / INGESTION
ingestSingleKlineFileJob               -> SINGLE_FILE_INGESTION / INGESTION
discoverAndIngestKlineJob              -> DISCOVERY_AND_INGESTION / INGESTION
ensureCandlePartitionsJob              -> CANDLE_PARTITION_PREPARATION / PROCESSING
aggregateKlineCandlesJob               -> CANDLE_AGGREGATION / PROCESSING
generateChartWindowFeaturesJob         -> FEATURE_GENERATION / PROCESSING
runDailyMarketDataPipelineJob          -> DAILY_PIPELINE / PIPELINE
runManualDailyMarketDataPipelineJob    -> MANUAL_DAILY_PIPELINE / PIPELINE
auditHistoricalBinanceDayJob           -> HISTORICAL_DAY_AUDIT / AUDIT
runHistoricalMonthRecoveryJob          -> HISTORICAL_MONTH_RECOVERY / RECOVERY
```

## 기존 일일 API와의 관계

기존 `/executions`, `/executions/current`, `/runs`, `/symbol-runs` 계약은 삭제하거나 필드를 줄이지 않는다.
이 API들은 일일 배치의 backlog 대상일, 심볼별 상태, expected file 같은 상세 화면용이다. 공통 화면의
최상위 실행 목록과 현재 실행은 `/job-executions` 계열을 사용하고, `DAILY_PIPELINE` 또는
`MANUAL_DAILY_PIPELINE`을 선택했을 때 기존 일일 상세로 연결한다.

공통 metadata 도입 전 실행은 해당 환경에 Spring Batch metadata가 남아 있던 경우에만 공통 목록에
나온다. 기존 일일 실행 이력은 계속 `/executions`에서 조회할 수 있다.
