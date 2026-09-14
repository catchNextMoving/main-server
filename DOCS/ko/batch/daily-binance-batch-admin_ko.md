# Binance 일일 배치 어드민 조회 계약

이 계약을 실행하는 배치 클래스는 [일일 배치 코드 지도](code/01-daily_ko.md)에 정리한다.

## 기준

기본 경로는 `/api/v1/admin/batch/binance`다. 기존 Google OAuth 세션을 사용하며 모든 요청에서 서버가
현재 사용자 row의 `UserRole.ADMIN`을 다시 확인한다. 목록의 `page`는 1부터 시작하고 `size`는 최대 100이다.

- `targetDay`: 수집하는 UTC 캔들 날짜
- `executedOn`: `startedAt`을 `Asia/Seoul`로 변환한 실제 Spring Batch 수행일
- `asOf`: 심볼 현재 상태를 조회한 시각
- 자동 polling은 계약에 포함하지 않는다. 화면 진입, 필터 변경, 페이지 이동, 명시적 새로고침에서 조회한다.

날짜 run은 `targetDay + scopeKey`의 장기 누적 상태이고, batch execution은
`runDailyMarketDataPipelineJob` 한 번의 실제 실행이다. 둘은 같은 단위가 아니다.

## 계약 범위

이 문서의 `/executions`, `/runs`, `/symbol-runs`는 자동·수동 **일일** 배치의 상세 계약이다. 모든 Job의
공통 실행 목록·현재 실행·step 처리량과 월별 복구 집계는 `common-binance-batch-admin_ko.md`의
`/job-executions` 계열을 사용한다. 기존 일일 응답과 필드는 그대로 유지한다.

## 수동 일일 실행

- `POST /manual-requests`
- `GET /manual-requests?page=1&size=20`
- `GET /manual-requests/{requestId}`

이 POST는 선택한 UTC 하루만 처리하며 자동 coordinator의 backlog 탐색을 하지 않는다.
월별 누락분은 별도 `POST /historical-recovery/manual-requests`로 실행한다.
GET 요청 이력은 `DAILY`/`MONTHLY`를 함께 반환하며, 일별 응답은 `targetMonth:null`, 월별 응답은
`targetDay:null`이다. [월별 프론트 연동 계약](monthly-recovery-frontend-integration_ko.md)을 참고한다.

```json
{
  "targetDay": "2026-07-29",
  "marketTypes": ["SPOT", "USD_M_FUTURES"],
  "sourceIntervals": ["5m", "1h", "1d"],
  "symbolSelectionMode": "EXPLICIT",
  "symbols": ["BTCUSDT", "ETHUSDT"],
  "reason": "운영 데이터 복구"
}
```

- `marketTypes`가 없거나 빈 배열이면 `SPOT`, `USD_M_FUTURES` 전체를 확정값으로 저장한다.
- `sourceIntervals`가 없거나 빈 배열이면 `5m`, `1h`, `1d` 전체를 확정값으로 저장한다.
- `symbolSelectionMode` 기본값은 `EXPLICIT`이다. 이때 `symbols`는 하나 이상 필요하며 대문자로 정규화한다.
- `symbolSelectionMode=ALL`이면 `symbols`는 비워야 한다. 선택 시장·USDT의 카탈로그 전체를 대상으로 하며,
  현재 거래 상태 때문에 제외하지 않는다. 다만 provider 상장 시각이 대상일 이후로 명확한 심볼은 제외하고
  나머지는 해당 날짜 ZIP/CHECKSUM 존재 여부로 처리한다.
- quote asset은 현재 `USDT`로 고정한다.
- `5m` 선택은 `5m,15m,30m`, `1h` 선택은 `1h,2h,4h,6h,8h,12h`,
  `1d` 선택은 `1d,3d,1w,1M,1y` 캔들 생성을 의미한다.
- fixed-window feature는 선택된 묶음 중 현재 feature 정책이 지원하는 interval만 생성한다.
- 명시한 심볼은 현재 `TRADING` 상태 여부로 제거하지 않는다. 해당 시장·심볼·날짜의 Binance Data Vision
  ZIP/CHECKSUM 존재 여부가 실제 처리 가능 여부를 결정한다.

POST는 `202 Accepted`와 저장된 요청을 반환한다. 요청 상태는 `QUEUED`, `LAUNCH_REQUESTED`,
`LAUNCH_FAILED`, `WAITING_FOR_LOCK`, `RUNNING`, `COMPLETED`, `COMPLETED_WITH_WARNINGS`, `FAILED`다.
응답의 `sourceIntervals`는
수집 기준봉, `generatedIntervals`는 생성될 전체 캔들 묶음이다.
일부 심볼이 정상 완료됐지만 대상 run에 `WAITING_SOURCE`, `STALE`, `FAILED`, `RETRY_EXHAUSTED` 상태가
남으면 수동 Job과 요청은 `COMPLETED_WITH_WARNINGS`로 종료한다. 완료 심볼이 하나도 없거나 인프라 예외로
파이프라인 결과를 얻지 못하면 `FAILED`다. 대상 run 자체는 재시도 가능성을 보존하기 위해 현재 상태를
유지하며, execution target과 연결된 run 상세에서 심볼별 원인을 확인한다. 개별 심볼 실패는 다른 심볼의
처리를 중단시키지 않는다. 수동 요청은 감사 실행 생성이 성공한 뒤 `RUNNING`으로 전환하며, Job 초기화가
실패하거나 감사 종료 기록이 실패하더라도 Spring Batch의 최종 상태에 따라 반드시 `COMPLETED` 또는
`COMPLETED_WITH_WARNINGS`, `FAILED`로 확정한다. 이 상태 동기화는 실행 리스너에서 수행하며 polling을
사용하지 않는다.

운영 Docker 환경에서는 API 컨테이너가 호스트의 systemd나 sudo를 직접 호출하지 않는다. API는 요청 저장 직후
호스트의 systemd socket activation endpoint에 숫자 request id 한 줄만 전달하고 `STARTED` 응답을 받아야
`LAUNCH_REQUESTED`로 응답한다. 호스트 실행기는 이 이벤트가 들어올 때만 `weasel-batch` one-shot 컨테이너를
시작하며, timer나 주기적인 DB queue 조회를 사용하지 않는다. 시장·심볼·날짜 같은 사용자 입력은 socket이나
명령행에 넣지 않고 배치 프로세스가 DB 요청을 다시 읽는다.

운영 기본 launcher mode는 `unix-socket`이고 socket 경로 기본값은
`/run/catchnexttrading/manual-batch.sock`이다. 연결 실패, 응답 timeout 또는 거부는 요청을
`LAUNCH_FAILED`로 기록한다. launcher를 비활성화한 로컬 환경에서는 요청을 `QUEUED`로 저장하며 다음 명령으로
같은 Job을 직접 실행할 수 있다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-manual-daily-pipeline --manual-request-id=123"
```

## 현재 실행

`GET /executions/current`

```json
{
  "execution": null
}
```

`STARTING`, `STARTED`, `STOPPING` 중 현재 실행 표시 TTL이 유효한 가장 최근 실행만 `execution`에 반환한다.
없거나 표시 TTL이 만료됐으면 명시적으로 `null`이다. 다음 배치가 시작될 때 남아 있는 활성 실행 row는
비정상 종료된 이전 실행으로 판단해 `FAILED`와 감지 시각을 기록한다. 그 실행에서
`PROCESSING_TARGET`이던 대상도 같은 트랜잭션에서 `FAILED`와 감지 시각·소요 시간을 기록한다.
내부 `lastActivityAt`은 별도 주기 작업이나 심볼 파이프라인 단계가 아니다. 실행 시작, 대상일 처리 시작,
대상일 처리 완료 같은 execution 감사 상태 변경 시각이며, 각 변경 때 `visibleUntil`을 2시간 연장한다.
이 값은 작업 소유권이나 DB row lock이 아니라 `/executions/current`에서 현재 실행으로 인정하는 표시
유효기간(TTL)이다. 정상적인 10~15분 실행은 별도 주기 갱신 없이 각 상태 변경만으로 충분하다. 기존 DB
컬럼명 `heartbeat_at`, `lease_until`은 migration 호환을 위해 유지한다.

## 실행 이력

`GET /executions?executedOn=2026-08-15&page=1&size=20`

`executedOn`을 생략하면 전체 실행을 최신순으로 반환한다. 지정하면 `startedAt`이 해당 KST 날짜의
`00:00:00` 이상 다음 날 `00:00:00` 미만인 실행만 반환한다.

```json
{
  "items": [
    {
      "batchExecutionId": 1,
      "triggerType": "AUTOMATIC",
      "manualRequestId": null,
      "scopeKey": "BINANCE:ALL",
      "status": "STARTED",
      "currentStage": "PROCESSING_TARGET",
      "currentTargetDay": "2026-07-24",
      "plannedTargetCount": 4,
      "completedTargetCount": 1,
      "startedAt": "2026-08-15T01:00:00Z",
      "completedAt": null,
      "durationMs": null,
      "targets": [
        {
          "targetDay": "2026-07-23",
          "runId": 10,
          "status": "COMPLETED",
          "selectionReason": "REQUESTED",
          "startedAt": "2026-08-15T01:00:00Z",
          "completedAt": "2026-08-15T01:10:15Z",
          "durationMs": 615000
        }
      ]
    }
  ],
  "pagination": {"page": 1, "size": 20, "totalElements": 1, "totalPages": 1}
}
```

- `batchExecutionId`는 Spring Batch `JobExecution` ID다.
- `triggerType`은 `AUTOMATIC` 또는 `MANUAL`이다. 수동 실행이면 `manualRequestId`가 요청 이력을 가리킨다.
- `execution.durationMs`는 Job 시작부터 종료까지의 전체 시간이다.
- `targets[].durationMs`는 coordinator가 해당 UTC 대상일 파이프라인을 호출한 시점부터 반환 또는 실패까지의 시간이다.
- `targets`는 실행 준비 단계에서 계획 대상일을 전용 테이블에 스냅샷으로 저장한다. 이후 run 목록으로 대상일을 역산하지 않는다.
- 준비 step이 재시작돼도 최초 계획 완료 시각과 target snapshot을 재사용하며 대상 목록을 다시 계산하지 않는다.
- 요청 기준일은 `REQUESTED`, 함께 복구하도록 계획된 과거 날짜는 `BACKLOG`다.
- 대상 처리 전에는 `PLANNED`, 처리 중에는 `PROCESSING_TARGET`, 종료 뒤에는 그 날짜 run의 처리 결과 상태를 저장한다.
- `currentStage`는 개별 심볼의 세부 단계가 아니라 실행의 `PREPARING`, `PROCESSING_TARGET`,
  `COORDINATING`, `FINALIZING` 위치를 나타낸다.
- 과거 실행의 새 진행·시간 필드는 `null` 또는 기본값일 수 있다.

## 날짜 run과 심볼 상세

- `GET /runs?targetDay=&status=&page=1&size=20`
- `GET /runs/{runId}`
- `GET /runs/{runId}/symbols?status=&statusGroup=&marketType=&query=&page=1&size=50`
- `GET /symbol-runs/{symbolRunId}`

날짜 run은 기대/준비/누락/확인 오류/적재 성공/실패 파일 수와 원본 캔들, 파생봉, Feature 처리량을 제공한다.
심볼 상세는 단계별 시작·종료 시각, 실패 단계와 메시지, expected file과 실제 파일 적재 상태를 제공한다.
`DailyRunSummary.targetDurationMs`는 해당 run을 참조한 가장 최근 execution target의 `durationMs`를
응답 시점에 투영한다. 같은 run이 여러 execution에서 재처리됐으면 execution `startedAt`, execution id,
target id 순으로 가장 최신인 target을 선택한다. 최신 target이 처리 중이거나 target 기록이 없으면 `null`이다.
목록은 현재 페이지의 run id 전체를 한 번에 조회하며 run별 추가 쿼리를 실행하지 않는다.

실행 시간은 날짜 run 테이블에 중복 저장하지 않는다. 전체 Job 시간과 UTC 대상일별 시간의 단일 원천은
각각 execution과 그 `targets` 스냅샷이다. `DailyRunSummary`에는 `targetStartedAt`, `targetCompletedAt`,
`batchExecutionId`를 제공하지 않는다.
날짜 run은 심볼별 파이프라인 단계 시각·실행 token·lease를 소유하지 않는다. 심볼별 단계 시각은
`/symbol-runs/{symbolRunId}`의 `timeline`만 사용한다.

심볼 목록은 `statusGroup=UNFINISHED`를 지원한다. `UNFINISHED`는 `status <> COMPLETED`를 의미하며
상태 그룹 조건을 DB 페이지 쿼리에 먼저 적용한 뒤 `totalElements`, `totalPages`, 현재 페이지 items를 계산한다.
개별 `status`와 함께 전달하면 두 조건을 모두 만족하는 항목만 반환한다.

- `sourceCheckAttemptCount`: ZIP/CHECKSUM 공개 확인 횟수
- 심볼 응답의 `pipelineAttemptCount`: 해당 심볼의 적재·집계·Feature 파이프라인 실행 횟수
- `consecutivePipelineFailureCount / pipelineFailureLimit`: 같은 실패 단계의 연속 실패와 run 생성 시 저장된 종료 기준
- `dataFile.attemptCount`: 개별 파일 적재 claim 횟수

`FAILED`는 재시도 가능, `RETRY_EXHAUSTED`는 pipeline 재시도 소진, `STALE`은 소스 공개 대기 소진이다.

## 현재 심볼 현황

- `GET /symbol-lifecycle/current/summary?assetClass=crypto&exchange=BINANCE`
- `GET /symbol-lifecycle/current?assetClass=crypto&exchange=BINANCE&category=ALL&page=1&size=50`

`observedOn`은 사용하지 않는다. 지원 분류는 `ALL`, `ACTIVE`, `NOT_TRADING`,
`UNSUPPORTED_CANDIDATE`, `UNSUPPORTED_COMPLETED`다. `NEW`는 현재 상태 계약에 포함하지 않는다.

```json
{
  "asOf": "2026-08-17T01:00:00Z",
  "observationZone": "Asia/Seoul",
  "activeSymbolCount": 980,
  "notTradingSymbolCount": 12,
  "unsupportedCandidateCount": 8,
  "unsupportedCompletedCount": 1
}
```

목록 응답은 `asOf`, `observationZone`, `category`, `items`, `pagination`을 반환하며 각 item은
구체적인 `lifecycleCategory`를 가진다.

- `ACTIVE`: 현재 상태가 `TRADING`이고 `missing_observation_count = 0`인 실제 거래 가능 심볼
- `NOT_TRADING`: 현재 상태가 `BREAK`, `HALT`, `UNKNOWN`이고 `missing_observation_count = 0`인 카탈로그 잔존 심볼
- `UNSUPPORTED_CANDIDATE`: 현재 `DELISTED`가 아니고 `missing_observation_count > 0`
- `UNSUPPORTED_COMPLETED`: 현재 상태가 `DELISTED`인 미지원 확정 심볼
- `ALL`: 위 네 현재 상태의 합집합. 심볼 하나는 정확히 한 분류에만 속한다.

`ACTIVE`는 단순히 `DELISTED`가 아닌 심볼을 의미하지 않는다. Binance provider 상태가 실제 `TRADING`인
심볼만 포함한다. `BREAK`, 정산 중인 `HALT`, 상장 대기 등 `UNKNOWN`은 `NOT_TRADING`으로 분리한다.

`UNSUPPORTED_COMPLETED`는 특정 날짜의 이벤트가 아니다. 상태 이력은 확정 원인과 최근 관측 시각을 보조하지만,
목록 포함 여부는 `market_symbol`의 현재 확정 상태를 기준으로 한다.

## UTC 대상일별 심볼 변경 이벤트

- `GET /symbol-lifecycle/events/summary?targetDay=2026-08-16`
- `GET /symbol-lifecycle/events?targetDay=2026-08-16&eventType=ALL&page=1&size=20`
- `GET /symbol-lifecycle/events/summary`
- `GET /symbol-lifecycle/events?eventType=ALL&page=1&size=20`

지원 event type은 `ALL`, `NEW`, `UNSUPPORTED_COMPLETED`다. 이 API는 현재 상태 API와 달리 특정 UTC
대상일 처리 중 발생한 변경 이력을 반환한다. `targetDay`는 선택값이다. 지정하면 해당 UTC 대상일만,
생략하면 전체 UTC 대상일의 이벤트를 조회한다. 전체 조회의 summary와 list 최상위 `targetDay`는 `null`이고,
각 item은 저장된 `targetDay`와 `runId`를 그대로 반환한다. 목록은 `occurredAt`, event id 내림차순의 최신
이벤트순이며 event type 필터와 서버 페이지네이션은 날짜 지정 여부와 관계없이 동일하게 적용한다.

```json
{
  "targetDay": "2026-08-16",
  "newSymbolCount": 2,
  "unsupportedCompletedCount": 1
}
```

각 이벤트는 `eventId`, `eventType`, `targetDay`, `runId`, `symbolId`, 거래소·시장·심볼 표시 정보,
`occurredAt`, `reasonCode`를 반환한다. `targetDay`와 `runId`는 심볼 변경을 발생시킨 daily run을 기준으로
이벤트 생성 시점에 별도 컬럼과 FK로 저장한다. `occurredAt`의 UTC/KST 달력 날짜로 대상일을 역산하지 않는다.
DB도 `(daily_run_id, target_day)` 복합 FK로 두 값이 같은 run을 가리키도록 보장한다.

일일 coordinator와 독립 심볼 카탈로그 동기화 Job은 Binance `exchangeInfo` 응답을 DB 트랜잭션 밖에서
먼저 수집한 뒤, 같은 트랜잭션 경로로 catalog 반영, 해당 UTC 날짜 run 확보, 이벤트 저장을 수행한다.
따라서 외부 HTTP 대기 중 DB 트랜잭션을 유지하지 않으며 DB 반영 세 단계는 함께 commit/rollback된다. backlog만 처리하는 실행은 현재 요청일의
카탈로그 이벤트를 과거 backlog run에 연결하지 않는다. 같은 run·심볼·event type의 재실행은 중복 저장하지 않는다.
카탈로그 동기화는 `run-daily-pipeline` 준비 단계의 내부 기능이며 별도 `sync-symbols`,
`check-daily-source` Job은 제공하지 않는다. 준비 단계는 PostgreSQL session advisory lock을 사용한다.
lock을 얻지 못한 실행은 외부 HTTP나 DB 갱신 전에 `ALREADY_RUNNING`으로 실패하며, 캔들 적재·파생봉·Feature
worker는 이 lock의 대상이 아니다.

- `NEW`: 해당 run의 카탈로그 동기화에서 처음 생성된 심볼
- `UNSUPPORTED_COMPLETED`: provider의 명시적 delist 또는 누락 관측 임계치 도달로 현재 미지원이 확정된 심볼
- 명시적 provider delist의 `reasonCode`: `PROVIDER_STATUS_DELISTED`
- 누락 관측 확정의 `reasonCode`: `MISSING_FROM_EXCHANGE_INFO_CONFIRMED`

## 프론트 표시 기준

- 공통 상단 현재 실행과 전체 이력은 `/job-executions/current`, `/job-executions`를 사용한다.
- 일일 배치를 선택한 뒤 backlog 대상일과 심볼 상세는 기존 `/executions`, `/runs`, `/symbol-runs`를 사용한다.
- 전체 작업시간은 execution `durationMs`, 날짜별 처리시간은 target `durationMs`로 표시하고 서로 합산하지 않는다.
- 날짜 run 카드의 처리시간은 `DailyRunSummary.targetDurationMs`를 사용한다. `null`이면 처리 중 또는 기록 없음으로 표시한다.
- 진행률은 `completedTargetCount / plannedTargetCount`, 현재 위치는 `currentStage`와 `currentTargetDay`로 표시한다.
- 대상일 badge에 `selectionReason`을 표시해 요청일과 backlog 복구일을 구분한다.
- 생명주기는 날짜 선택 UI 없이 현재 상태만 표시한다.
- 현재 심볼 요약은 `activeSymbolCount`를 거래 가능 수로 표시하고 `notTradingSymbolCount`를 별도 표시한다.
- 현재 심볼 목록과 필터는 `NOT_TRADING`을 허용하며 `BREAK`, `HALT`, `UNKNOWN` 상태를 거래 가능으로 표시하지 않는다.
- 별도의 UTC 대상일 이벤트 영역은 event summary와 event list를 사용하고 현재 상태 건수와 합산하지 않는다.
- 미완료 심볼 탭은 `statusGroup=UNFINISHED`를 사용하며 내려받은 현재 페이지만 다시 필터링하지 않는다.
- 오류 메시지는 HTML로 해석하지 않고 일반 텍스트로 렌더링한다.

벡터 단계의 준비·저장 대기·저장 시간은 [벡터 생성·저장 시간 계약](feature-stage-monitoring_ko.md)을 따른다.
