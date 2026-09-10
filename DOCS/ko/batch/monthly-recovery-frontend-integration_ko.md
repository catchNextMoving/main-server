# 월별 누락분 복구: 어드민 프론트 연동

요청 이후 배치 내부 처리는 [월별 복구 코드 지도](code/02-recovery-importing-audit_ko.md)를 참고한다.

기본 경로: `/api/v1/admin/batch/binance`. 기존 Google OAuth 세션과 ADMIN 권한을 사용한다.
백오피스에서 UTC 대상 월을 선택해 Binance Data Vision 원장 검사 → 누락 원본 캔들 적재 → 파생봉 →
Feature 생성까지 기존 `runHistoricalMonthRecoveryJob`을 실행한다.

## 실행 요청

`POST /historical-recovery/manual-requests`

```json
{
  "targetMonth": "2023-07",
  "marketTypes": ["SPOT", "USD_M_FUTURES"],
  "symbolSelectionMode": "EXPLICIT",
  "symbols": ["BTCUSDT", "ETHUSDT"],
  "reason": "월별 누락분 복구"
}
```

| 필드 | 계약 |
| --- | --- |
| `targetMonth` | 필수 `yyyy-MM`. 현재 UTC 월보다 이전의 월만 허용 |
| `marketTypes` | 생략/빈 배열이면 `SPOT`, `USD_M_FUTURES` 모두 선택. `COIN_M_FUTURES` 미지원 |
| `symbolSelectionMode` | 기본 `EXPLICIT`. 전체 실행은 명시적으로 `ALL` 선택 |
| `symbols` | `EXPLICIT`이면 하나 이상. 공백 제거·대문자화·중복 제거. `ALL` 모드에서는 생략 또는 `[]` |
| `reason` | 선택, 공백 제거 후 최대 500자 |

전체 심볼 실행 예: `{"targetMonth":"2023-07","symbolSelectionMode":"ALL"}`.
`symbols:["ALL"]`은 허용하지 않는다. 전체 모드는 현재 거래 중인 심볼만이 아니라 선택 시장의 과거
카탈로그를 검사한다. 대상 월 원본의 존재 여부가 실제 복구 대상을 결정한다.

quote asset은 `USDT`, 기준봉은 `5m,1h,1d`로 고정한다. 월별 요청에는 기준봉/단계/worker 선택 필드가 없다.
파생 캔들은 `15m,30m,2h,4h,6h,8h,12h,3d,1w,1M,1y`까지 만들며 Feature 범위는 배치 서버 정책을 따른다.

## 응답과 상태 조회

POST는 `202 Accepted`와 기존 수동 요청 응답을 반환한다. 주요 값은 다음과 같다.

```json
{
  "requestId": 123,
  "periodType": "MONTHLY",
  "targetDay": null,
  "targetMonth": "2023-07",
  "status": "LAUNCH_REQUESTED",
  "launchMode": "SYSTEMD_SOCKET",
  "launchMessage": "START_REQUESTED"
}
```

위 예시는 일부 필드다. 응답에는 확정된 시장·심볼·기준봉·생성봉·quote asset, `requestedByEmail`,
`reason`, `errorMessage`, `createdAt`, `launchRequestedAt`, `startedAt`, `completedAt`도 포함된다.
시각은 UTC ISO 문자열이며 화면 표시 시 현지 시간대로 변환한다.

- `GET /manual-requests/{requestId}`: 해당 요청의 최신 상태. 조회 응답의 `launchMode`, `launchMessage`는 `null`.
- `GET /manual-requests?page=1&size=20`: 일별/월별 공통 요청 이력. `periodType`으로 구분한다.
  일별 응답은 기존 필드를 유지하고 `targetMonth:null`이 추가된다. 월별은 `targetDay:null`이다.
- 목록은 `{items, pagination}`이며 페이지는 1부터, size는 최대 100이다.

| 요청 상태 | 화면 의미 |
| --- | --- |
| `LAUNCH_REQUESTED` | 실행 요청 전달됨. 아직 복구 완료가 아님 |
| `QUEUED` | 실행기 비활성화로 저장만 됨. 자동 실행을 기다리는 상태로 안내하지 않음 |
| `LAUNCH_FAILED` | 실행기 연결/시작 요청 실패. `errorMessage` 표시 |
| `WAITING_FOR_LOCK` | 다른 월별 복구 실행의 잠금 해제를 기다림. 호스트 재시도 대상 |
| `RUNNING` | 복구 실행 중 |
| `COMPLETED` | 정상 완료 |
| `COMPLETED_WITH_WARNINGS` | Job은 종료했으나 실패 또는 원본 미완료 task가 있음 |
| `FAILED` | Job 전체 실패 |

화면 진입·새로고침 시 요청/실행 상태를 다시 조회한다. POST 중 중복 제출을 막고, 응답을 받지 못했을 때는
이력을 먼저 확인한다. POST는 호출마다 새 요청을 생성하며 멱등 키를 지원하지 않는다.
재시도는 같은 범위로 새 POST를 보내면 된다. 기존 복구 task의 완료 단계를 보존하고 최초 미완료 단계부터
이어지며, 원본 부재나 재시도 한도 소진은 원인 조치가 필요할 수 있다.

## 실행 상세와 실패 심볼

- `GET /job-executions?jobName=runHistoricalMonthRecoveryJob&page=1&size=20`
- `GET /job-executions/current`
- `GET /job-executions/{executionId}`

공통 실행 응답 `parameters.manualRequestId`(문자열)와 `requestId`를 비교해 연결한다.
`parameters.targetMonth`는 실제 요청 월이다. 잠금 대기/실행 시작 전에는 실행 ID가 아직 없을 수 있다.
요청 상태와 Spring Batch 원본 `status`는 다른 열거형이며, 공통 실행 화면은 `effectiveStatus`로 경고를 표시한다.

실행 상세의 `historicalRecovery`는 **대상 월 전체의 현재 상태 집계**다. 요청에서 선택한 심볼만의 집계나
과거 실행 당시 snapshot이 아니다. 실행 당시 결과는 `steps[].metrics`를 사용한다.

- `GET /historical-recovery/tasks?targetMonth=2023-07&status=FAILED&marketType=SPOT&page=1&size=50`
- 원본 미완료는 `status=SOURCE_INCOMPLETE`, 심볼 검색은 `query=BTCUSDT`.
- `GET /historical-recovery/tasks/{taskId}`에서 `failureStage`, `errorMessage`, 단계 완료 시각을 확인한다.

공통 조회 세부 계약: [공통 배치 어드민 문서](common-binance-batch-admin_ko.md).

## 오류 및 운영 전제

입력 오류는 400이며 월 검증 코드는 `MANUAL_BATCH_TARGET_MONTH_REQUIRED`,
`MANUAL_BATCH_TARGET_MONTH_INVALID`다. 범위 오류 코드는 기존 `MANUAL_BATCH_MARKET_UNSUPPORTED`,
`MANUAL_BATCH_SYMBOL_REQUIRED`, `MANUAL_BATCH_SYMBOL_SCOPE_CONFLICT`, `MANUAL_BATCH_SYMBOL_INVALID`,
`MANUAL_BATCH_REASON_TOO_LONG`을 사용한다. 업무 오류 응답은 `{code,message,details}`다.
미로그인은 401, ADMIN 권한 부족은 403, 없는 요청 조회는 404다. 실행기 실패는 저장된 요청의 상태로
전달되므로 **HTTP 202만 보고 성공 완료로 표시하지 않는다**.

API와 배치 이미지를 함께 갱신해야 한다. 기존 숫자 요청 ID 기반 Unix socket/systemd 실행기를 재사용하며,
배치는 저장된 `periodType`이 `MONTHLY`이면 월별 복구 Job으로 분기한다. 기존 일별 실행 명령도 호환된다.
추가 DB migration이나 호스트 socket 프로토콜 변경은 없다. 월별 복구는 전용 잠금과 종료 코드 75를 사용하며,
호스트에 기존 수동배치의 잠금 대기 재시도 구성이 있어야 한다.
실행기가 꺼진 로컬 환경의 직접 실행: `--job=run-historical-month-recovery --manual-request-id=123`.

## 프론트 전달 프롬프트

어드민 백오피스 배치 화면에 “월별 누락분 복구” 실행을 추가해 주세요.
이 문서의 POST 계약으로 UTC 대상 월·시장·전체/개별 심볼·사유를 보내고, 기존 일별 실행은 유지해 주세요.
공통 수동 요청 이력에서 DAILY/MONTHLY와 대상일/월을 구분하고, 요청 상태·공통 실행 상세·실패 심볼 조회를
연결해 주세요. 202 접수, 실행기 비활성/실패, 잠금 대기, 경고 포함 완료를 구분하고 입력 검증과 ADMIN 권한을
반영해 주세요. UI 구성은 프론트의 기존 패턴을 따르며 사용자 문구는 ko/en을 지원해 주세요.
