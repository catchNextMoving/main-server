# Binance 일일 배치 어드민 조회 계약

## 목적

Binance 일일 자동화의 운영 상태를 로그 없이 확인할 수 있는 관리자 전용 조회 API와 화면 기준을 정의한다.
1차 구현은 조회 가시성에 집중하며 자동 polling, 배치 강제 실행, 상태 수동 변경은 포함하지 않는다.

## 날짜 기준

- 일일 배치의 `targetDay`는 수집 대상 UTC 날짜다.
- 심볼 생명주기 `observedOn`은 운영자가 심볼 카탈로그 변화를 확인하는 KST 날짜다.
- API는 두 날짜를 섞지 않으며 생명주기 응답에 `observationZone=Asia/Seoul`을 명시한다.

## 운영 상태 해석

### 날짜·심볼·파일 상태

- 날짜 run은 기대/준비/누락/확인 오류/적재 성공/적재 실패 파일 수와 집계·feature 결과 합계를 제공한다.
- 심볼 run은 현재 단계, 실패 단계와 오류 메시지를 제공한다.
- expected file은 ZIP/CHECKSUM 공개 상태와 연결된 `market_data_file` 적재 상태를 제공한다. `CHECK_ERROR`와 `checkErrorMessage`는 HTTP timeout·5xx 같은 확인 실패이며 실제 미공개 상태가 아니다.

시도 횟수는 의미가 다르므로 다음 세 값을 별도로 표시한다.

- `sourceCheckAttemptCount`: Binance ZIP/CHECKSUM 공개 확인 횟수
- `pipelineAttemptCount`: 심볼 단위 적재·집계·feature 파이프라인 실행 횟수
- `consecutivePipelineFailureCount` / `pipelineFailureLimit`: 현재 실패 단계의 연속 외부 실행 실패 횟수와 날짜 run 생성 시 저장된 자동 종료 기준
- `dataFile.attemptCount`: 개별 파일 적재 claim 횟수

소스 공개 지연은 3회에 `SOURCE_NOT_READY`, 6회에 `STALE`이 된다. 다운로드·적재·집계·feature는
동일 단계의 외부 실행이 run에 저장된 `pipelineFailureLimit`에 도달하면 `RETRY_EXHAUSTED`가 되며 coordinator 자동 대상에서
제외된다. `retryExhaustedAt`과 `failureStage`로 종료 시각과 원인을 구분한다.

- `FAILED`: 적재·집계·feature 실행이 실패했지만 저장된 제한에 아직 도달하지 않아 다음 coordinator 실행에서 재시도할 수 있다.
- `RETRY_EXHAUSTED`: 동일 pipeline 단계의 연속 실패가 저장된 제한에 도달한 최종 pipeline 실패다.
- `STALE`: ZIP/CHECKSUM 공개가 stale 기준까지 완료되지 않은 최종 source 실패다. 모든 실패의 상위 또는 후속 상태가 아니다.
- `CHECK_ERROR`: 파일이 없다고 확인한 상태가 아니라 확인 요청 자체가 실패한 expected-file 상태다. 공개 지연 횟수에 포함하지 않고 다음 외부 배치에서 다시 확인한다.

날짜 run은 일부 심볼의 pipeline 실패로 먼저 `FAILED`였다가, 그 심볼이 회복되고 남은 미공개 심볼만 `STALE`이 되면 최종 집계 상태를 `STALE`로 바꾼다. 이때 과거 pipeline 실패의 `failedAt`과 `failureStage`는 제거하고 `errorMessage`는 stale 원인으로 교체한다. `pipelineAttemptCount` 같은 누적 시도 이력은 운영 이력이므로 유지한다.

### 심볼 생명주기

- `ALL`: 아래 네 분류를 하나의 페이지로 합친 목록. 한 심볼은 정확히 한 번만 나오며 각 항목의 `lifecycleCategory`로 실제 분류를 구분한다.
- `NEW`: 선택한 KST 날짜에 `first_seen_at`이 기록된 심볼
- `ACTIVE`: 현재 `DELISTED`가 아니고 `missing_observation_count = 0`이며 선택한 KST 날짜의 `NEW`가 아닌 심볼
- `UNSUPPORTED_CANDIDATE`: 현재 `missing_observation_count > 0`이고 아직 `DELISTED`가 아닌 심볼
- `UNSUPPORTED_COMPLETED`: 선택한 KST 날짜에 `DELISTED` 상태 이력이 기록된 심볼

분류는 `UNSUPPORTED_COMPLETED > NEW > UNSUPPORTED_CANDIDATE > ACTIVE` 우선순위의 단일 공통 SQL을 사용한다. 선택일에 신규이면서 미지원 후보인 심볼은 `NEW`, 같은 날 미지원 완료까지 된 심볼은 최종 상태인 `UNSUPPORTED_COMPLETED`로 한 번만 반환한다. 요약과 `ALL`/상태별 목록은 같은 분류식을 사용한다. 상태별 목록은 같은 분류식 안에서 category별 안전한 선행 조건을 적용해 scope·현재 상태·관측 이력 인덱스를 사용할 수 있게 한다.

미지원 후보는 날짜별 스냅샷이 아니라 현재 후보 상태다. 확정 목록은 상태 이력을 기준으로 날짜별 조회한다.
`assetClass`와 `exchange` 필터를 모든 생명주기 분류와 요약에 동일하게 적용한다. 기본값은 현재 운영 범위인
`crypto`, `BINANCE`다. 네 분류는 서로 겹치지 않는다.

## 권한

- 기존 Google OAuth 세션을 사용한다.
- 프론트엔드의 `/api/v1/auth/me` 역할 표시는 메뉴 노출을 위한 UX 정보다.
- 모든 `/api/v1/admin/**` 요청은 서버가 `google_sub`로 현재 사용자 row를 다시 조회하고 `UserRole.ADMIN`을 검사한다.
- 세션 authority 문자열만으로 관리자 권한을 부여하지 않는다.

## API

기본 경로는 `/api/v1/admin/batch/binance`다. 모든 목록 API의 `page`는 1부터 시작하고 `size`는 최대 100이다.

- `GET /runs?targetDay=2026-08-15&status=&page=1&size=20`
  - 최신 UTC 대상일 순 날짜 run 목록. `targetDay`와 `status`는 각각 선택 사항이며 함께 적용할 수 있다.
- `GET /runs/{runId}`
  - 날짜 run 상세와 전체 심볼 상태별 건수
- `GET /runs/{runId}/symbols?status=&marketType=&query=&page=1&size=50`
  - 실패, `STALE`, 지연 상태를 포함한 심볼 작업 목록
- `GET /symbol-runs/{symbolRunId}`
  - 단계별 시각과 `5m/1h/1d` expected-file 및 파일 적재 상세
- `GET /symbol-lifecycle/summary?assetClass=crypto&exchange=BINANCE&observedOn=2026-08-15`
  - 신규, 활성, 현재 미지원 후보, 해당 KST 날짜의 미지원 확정 건수
- `GET /symbol-lifecycle?assetClass=crypto&exchange=BINANCE&category=ALL|NEW|ACTIVE|UNSUPPORTED_CANDIDATE|UNSUPPORTED_COMPLETED&observedOn=2026-08-15&page=1&size=50`
  - 분류별 심볼 목록. `ALL`은 전체 분류를 통합 페이지네이션하며 모든 항목에 `lifecycleCategory`를 반환한다.

오류 응답은 `code`, `message`, `details`를 반환한다. 비로그인은 `401`, 비관리자는 `403`, 없는 run은 `404`, 잘못된 필터는 `400`이다.

## 화면 기준

- `/admin/batch/binance` 단일 운영 대시보드로 시작한다.
- 페이지 진입, 필터 변경, 페이지 이동, 명시적 새로고침 버튼과 브라우저 새로고침 때만 API를 호출한다.
- 일정 주기 polling은 사용하지 않는다.
- 상단에서 UTC 배치 대상일과 KST 심볼 관측일을 분리해 표시한다.
- 날짜 run 요약에는 심볼 전체/완료/실패/`RETRY_EXHAUSTED`/`STALE`/진행 건수와 파일 기대/준비/누락/확인 오류/적재 성공/실패 건수를 함께 표시한다.
- 심볼 목록은 장애 상태를 먼저 확인할 수 있도록 상태 필터와 심볼 검색을 제공한다.
- 상세 drawer 또는 panel에서 원인 메시지, 실패 단계, 세 종류의 시도 횟수, 파일별 상태를 표시한다.
- 원시 오류 메시지는 운영 정보로 표시하되 HTML로 해석하지 않고 일반 텍스트로 렌더링한다.

## 프론트엔드 구현 전달 프롬프트

```text
web-frontend 저장소의 main에서 새 전용 브랜치를 만들고 Binance 일일 배치 관리자 대시보드를 구현해줘.

기준 문서는 백엔드 저장소의 DOCS/ko/batch/daily-binance-batch-admin_ko.md다. 백엔드 API 기본 경로는
/api/v1/admin/batch/binance이며 기존 Google 세션과 /api/v1/auth/me의 user.role을 사용한다.

요구사항:
1. /admin/batch/binance route와 lazy-loaded AdminBinanceBatchPage를 추가한다.
2. role이 admin인 사용자에게만 계정 메뉴의 관리자 링크를 노출한다. 직접 URL 접근 시 비로그인은 로그인 안내,
   로그인한 비관리자는 접근 권한 없음 화면을 표시한다. 실제 보안은 서버의 403 응답을 기준으로 처리한다.
3. API 호출과 TypeScript request/response type은 src/lib/api/adminBatch.ts에 둔다. 모든 요청은
   credentials: 'include', cache: 'no-store'를 사용한다.
4. 자동 polling은 구현하지 않는다. 최초 진입, 필터/페이지 변경, 사용자가 누르는 새로고침 버튼에서만 다시 조회한다.
5. 상단에 UTC 배치 대상일과 KST 심볼 관측일을 명시적으로 구분한다.
6. 날짜 run 목록과 선택한 run 요약을 제공한다. 심볼 상태별 건수와 기대/준비/누락/확인 오류/적재 성공/적재 실패 파일 수를 표시한다. 확인 오류는 checkErrorFileCount로 실제 누락과 구분한다.
7. 심볼 작업 표에는 시장, 심볼, 상태, 준비 파일 수, 실패 단계, 오류 이유,
   sourceCheckAttemptCount, pipelineAttemptCount, consecutivePipelineFailureCount/pipelineFailureLimit를
   표시하고 상태/시장/심볼 검색 필터를 제공한다. RETRY_EXHAUSTED에는 retryExhaustedAt도 표시한다.
8. 심볼을 선택하면 상세 drawer 또는 panel에서 단계 timeline과 5m/1h/1d 파일별 상태 및 CHECK_ERROR의 checkErrorMessage,
   dataFile.attemptCount, rowCount/importedRowCount, lease, nextAttemptAt, errorMessage를 표시한다.
9. 별도 생명주기 영역에서 ALL, NEW, ACTIVE, UNSUPPORTED_CANDIDATE, UNSUPPORTED_COMPLETED의 건수와 목록을 제공한다.
   모든 요청에 선택한 assetClass와 exchange를 전달한다. ACTIVE는 activeSymbolCount를 사용하며 선택 날짜의 NEW와 겹치지 않는다.
   ALL 응답을 포함한 모든 목록 항목은 lifecycleCategory로 실제 분류를 판별한다. 후보는 missingObservationCount와
   lastMissingObservationDate를, 확정은 statusObservedAt과 reasonCode를 표시한다.
10. loading/error/empty/success 상태, 키보드 접근성, 모바일 가로 스크롤, 명시적 새로고침 진행 상태를 구현한다.
11. 사용자 문자열은 adminBatch i18n 파일에 두고 ko/en을 모두 추가한다.
12. 기존 App.tsx에는 상세 기능을 넣지 말고 AppRoutes, page, feature/API/i18n/CSS 경계를 유지한다.
13. 오류 메시지는 일반 텍스트로만 렌더링한다. dangerouslySetInnerHTML을 사용하지 않는다.
14. npm run lint, npm run typecheck, npm run build로 검증하고 변경 파일과 결과를 보고한다.

화면은 운영 도구답게 정보 밀도를 확보하되 상태 배지는 다음 의미로 일관되게 사용해줘:
COMPLETED=success, PREPARING/WAITING_SOURCE/READY=neutral,
INGESTING/AGGREGATING/GENERATING_FEATURES=progress,
SOURCE_NOT_READY=warning, STALE/FAILED/RETRY_EXHAUSTED=critical.
```
