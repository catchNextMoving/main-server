# 프론트 채팅 연동

## 모델
```text
chat_thread      -> 작업실 대화 1개
chat_message     -> 타임라인 메시지 1개
chat_attachment  -> 첨부 이미지
USER             -> 사용자 메시지
ASSISTANT        -> 백엔드/검색 응답 메시지
```

이미지 검색 결과는 같은 thread 안의 `ASSISTANT` 메시지에서 렌더링한다.

## 첫 메시지 전송
```text
POST /api/v1/chat/threads
Content-Type: multipart/form-data
```

필드:

```text
title       optional string
content     optional string
contentJson optional application/json part for search
images      required file[] for search
```

## 기존 thread 메시지 전송
```text
POST /api/v1/chat/threads/{threadId}/messages
Content-Type: multipart/form-data
```

필드:

```text
content     optional string
contentJson optional application/json part for search
images      required file[] for search
```

검색 요청은 이미지가 필수다. `content`는 optional이다.
응답은 `ChatMessageResponse`다. `USER` 메시지에는 thread 안에서 1부터 시작하는 사용자 요청 순번인 `userTurnIndex`가 포함된다.

## 검색 contentJson
```json
{
  "resultLimit": 20,
  "resultOffset": 0,
  "searchPreferences": {
    "searchProfile": "fixed_window",
    "timeframeMode": "ANY_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY",
    "productFormScope": "ANY"
  }
}
```

허용값:

```text
resultLimit: 10 | 20 | 30
resultOffset: 0 이상
searchProfile: fixed_window
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
productFormScope: SAME_PRODUCT_FORM | ANY
```

`resultLimit: null`은 보내지 않는다. 기본값은 `20`을 보낸다.

검색 프로필은 현재 MVP에서 `fixed_window`만 지원한다. 프론트가 `searchProfile`을 보내는 경우 `fixed_window`만 허용된다.
`searchProfile`을 생략하면 Spring API가 `fixed_window`를 기본값으로 저장한다.
Spring API는 이 설정을 검색 요청에 저장하고, 검색엔진 요청의 `search_options.filters`에도 아래처럼 전달한다.

```text
timeframeMode -> timeframe_mode
symbolMode -> symbol_mode
assetScope -> asset_scope
instrumentTypeScope -> instrument_type_scope
productFormScope -> product_form_scope
```

일반 사용자의 현물/선물 동일 설정은 `productFormScope`에 연결한다. `instrumentTypeScope`는 정확한 상품 유형 동일 검색에만 사용한다.

검색엔진 서버는 이 값을 UI 표시용 메타데이터가 아니라 후보군 제한 조건으로 사용해야 한다. 예를 들어 `symbolMode: SAME_SYMBOL_ONLY`는 query 차트 symbol을 식별한 뒤 같은 symbol만 검색한다는 의미다.

## thread 목록 조회
```text
GET /api/v1/chat/threads?limit=20
```

응답 순서 그대로 렌더링한다.

## thread 제목 수정
```text
PATCH /api/v1/chat/threads/{threadId}
Content-Type: application/json
```

요청:

```json
{
  "title": "새 분석 제목"
}
```

제목은 필수이며 공백 정리 후 1~120자여야 한다. 성공 응답은 갱신된 `ChatThreadResponse`이므로,
프론트는 응답의 `id`, `title`, `updatedAt`을 기준으로 현재 thread와 좌측 목록을 함께 갱신한다.

빈 제목이나 120자 초과는 `400 CHAT_INVALID_REQUEST`, 소유하지 않았거나 삭제된 thread는
`404 CHAT_THREAD_NOT_FOUND`다.

## thread 삭제
```text
DELETE /api/v1/chat/threads/{threadId}
```

응답:

```text
204 No Content
```

삭제는 soft delete다. 삭제된 thread는 좌측 목록에서 사라지고 일반 chat API로 조회되지 않는다.
같은 transaction에서 해당 thread의 `PENDING` / `RUNNING` 검색 요청을 `CANCELLED`로 전환하므로,
대기 중인 job은 시작하지 않고 실행 중인 job은 검색엔진 응답 이후 다음 단계나 결과 저장을 진행하지 않는다.
이미 진행 중인 검색엔진 HTTP 호출 자체는 즉시 중단되지 않을 수 있지만, 늦게 도착한 응답이 취소 상태를 덮어쓰지는 않는다.

thread의 `display` / `preview` 첨부 파일은 삭제 commit 이후 정리한다. 취소된 `PENDING` 검색의 `analysis`
임시 파일도 commit 이후 정리하고, `RUNNING` 검색의 `analysis` 파일은 실행 job의 종료 경로에서 정리한다.
파일 삭제 실패는 사용자 응답에 노출하지 않고 서버 `WARN` 로그에만 기록하므로 API 응답은 `204 No Content`를 유지한다.

## 제한
```text
사용자당 활성 thread 최대 40개
thread당 과정 최대 40개
```

과정은 `USER` 메시지 1개를 뜻한다. `ASSISTANT` 메시지는 카운트하지 않는다.

41번째 활성 thread를 만들려고 하면:

```text
HTTP 409 Conflict
```

```json
{
  "code": "CHAT_THREAD_LIMIT_EXCEEDED",
  "message": "Chat thread limit exceeded.",
  "details": {
    "maxThreads": 40
  }
}
```

한 thread 안에서 41번째 과정을 전송하려고 하면:

```text
HTTP 409 Conflict
```

```json
{
  "code": "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED",
  "message": "Chat thread process limit exceeded.",
  "details": {
    "maxProcessesPerThread": 40
  }
}
```

검색이 포함된 요청에는 별도의 동시 실행 제한이 적용된다.

```text
같은 thread에서 활성 검색 최대 1개
사용자당 서로 다른 thread의 활성 검색 최대 2개
활성 상태: PENDING, RUNNING
슬롯을 점유하지 않는 상태: NEEDS_INPUT, SUCCEEDED, FAILED, CANCELLED
```

같은 thread에 이미 활성 검색이 있으면 `HTTP 409 Conflict`와
`CHAT_THREAD_SEARCH_ALREADY_RUNNING`을 반환한다. 한 사용자가 서로 다른 두 thread에서 이미 검색 중이면
세 번째 thread의 검색 요청에 `HTTP 409 Conflict`와
`ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED`를 반환한다. 거절된 요청은 대기열에 넣지 않으며,
해당 요청에서 생성하려던 메시지와 신규 thread는 저장하지 않는다.

백엔드는 세션을 자동 생성하거나 자동 삭제하지 않는다. 프론트는 toast/alert로 안내하고 사용자가 직접 새 세션 생성 또는 기존 세션 삭제를 하게 한다.

## USER 계정 검색 횟수 제한

DB 계정 권한이 `USER`인 경우 구독 상품과 관계없이 최근 60분 동안 새 검색을 최대 20회 접수한다.
`ADMIN`은 시간당 제한에서 제외하지만 위의 동시 실행 제한은 그대로 적용한다. 정각 초기화가 아니라
요청 시점에서 60분을 거슬러 계산하며, 정확히 60분 전의 접수 기록은 제외한다.

이미지가 포함된 새 thread 생성과 기존 thread 메시지 전송에 같은 한도를 적용한다.
검색 요청이 저장된 시점을 기준으로 집계하므로 `NEEDS_INPUT`, 실패, 취소, 성공한 검색도 포함하고,
삭제한 thread의 검색도 포함한다. 텍스트만 전송, 결과·상태 조회, SSE 연결과 같은 검색의 내부
재시도는 추가 횟수를 소비하지 않는다. 접수가 거절되거나 트랜잭션이 롤백되면 횟수를 소비하지 않는다.

동시 실행 제한에 걸리지 않았지만 시간당 한도를 소진한 경우:

```http
HTTP/1.1 429 Too Many Requests
Retry-After: 120
```

```json
{
  "code": "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED",
  "message": "Search request limit exceeded. Please try again later.",
  "details": {
    "maxRequests": 20,
    "windowSeconds": 3600,
    "retryAfterSeconds": 120
  }
}
```

`retryAfterSeconds`는 다음 검색 슬롯이 열릴 때까지의 초이며 올림한 정수다. 프론트는 이 값으로
한국어·영어 대기 안내를 표시하고 자동 검색 재전송을 하지 않는다. 대기 시간은 응답 시점의 값으로,
다른 탭에서 한도를 사용하면 다음 요청이 다시 거절될 수 있다. 거절된 요청의 새 thread·메시지·첨부
DB 기록은 저장하지 않고 검색 작업도 실행하지 않는다.

API는 계정 DB 잠금을 검색 요청 저장 트랜잭션까지 유지하고, 공용 DB의 검색 기록과
`(user_id, created_at desc, id desc)` 인덱스를 사용한다. 배포·재시작으로 사용량이 초기화되지 않는다.
운영값은 `CHART_SEARCH_USER_MAX_REQUESTS`(기본 20),
`CHART_SEARCH_RATE_LIMIT_WINDOW_SECONDS`(기본 3600)로 지정하며 두 값 모두 양수여야 한다.
Blue와 Green에는 같은 값을 주입한다. 설정 한도를 낮췄거나 ADMIN에서 USER로 변경된 경우에도
현재 한도에 맞는 최근 검색 기록이 만료되어야 다시 접수할 수 있다.

## 메시지 조회
```text
GET /api/v1/chat/threads/{threadId}/messages?limit=50
```

메시지는 시간 오름차순으로 반환된다. 이미지는 `attachments[].contentUrl`을 사용하고,
사용자가 업로드한 원본 이미지 파일명은 `attachments[].originalFilename`으로 표시한다.
`messages[].userTurnIndex`는 thread 안의 `USER` 메시지 기준 1부터 시작하는 사용자 요청 순번이다. `ASSISTANT` 메시지는 `null`이다.

예시:

```json
{
  "id": 101,
  "threadId": 10,
  "role": "USER",
  "userTurnIndex": 18,
  "content": "비슷한 구간 찾아줘",
  "contentJson": {},
  "attachments": [
    {
      "id": 201,
      "type": "IMAGE",
      "storageProvider": "LOCAL",
      "storageKey": "chat-attachments/2026/08/1/example/display.jpg",
      "originalFilename": "bitcoin chart 2026.png",
      "mimeType": "image/jpeg",
      "fileSizeBytes": 182340,
      "width": 1080,
      "height": 1920,
      "sha256": "example-sha256",
      "metadataJson": {},
      "contentUrl": "/api/v1/chat/attachments/201/content",
      "createdAt": 1770000000
    }
  ],
  "createdAt": 1770000000
}
```

## 검색 이벤트 구독
```text
GET /api/v1/chart-search/stream?threadId={threadId}
Accept: text/event-stream
```

운영과 로컬 모두 세션 쿠키가 필요하다. 다른 origin에서 연결하는 로컬 프론트는
`new EventSource(url, { withCredentials: true })`를 사용한다. SSE는 안전한 GET 요청이므로
CSRF 헤더는 보내지 않는다.

연결 직후 이벤트 순서:

```text
connected
snapshot
```

`connected`에는 서버가 권장하는 재연결 간격이 SSE `retry` 필드로 포함된다. `snapshot`은
재연결 사이에 유실됐을 수 있는 이벤트를 DB 상태로 복구하기 위한 현재 상태다. 최신 검색
요청 최대 50개를 최신순으로 반환한다.

```json
{
  "threadId": 10,
  "serverTime": 1770000012,
  "requests": [
    {
      "requestId": 100,
      "threadId": 10,
      "userMessageId": 101,
      "assistantMessageId": 102,
      "status": "RUNNING",
      "stage": "SEARCHING",
      "searchMode": "IMAGE_ONLY",
      "assistantContentJson": {},
      "errorCode": null,
      "errorMessage": null,
      "createdAt": 1770000000,
      "completedAt": null
    }
  ]
}
```

검색 진행 이벤트 이름:

```text
chart-search
```

이벤트 데이터:

```json
{
  "requestId": 100,
  "threadId": 10,
  "userMessageId": 101,
  "assistantMessageId": 102,
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "assistantContentJson": {},
  "completedAt": 1770000012
}
```

SSE를 메인 업데이트 경로로 사용한다. `assistantMessageId`로 기존 assistant 메시지를 갱신한다.
서버는 15초마다 SSE comment heartbeat를 보내며 브라우저 JavaScript에는 이벤트로 전달되지
않는다. 배포 종료 시 `server-restarting` 이벤트를 보내고 연결을 완료한다. 브라우저는
`EventSource` 자동 재연결로 새 인스턴스에 연결해야 한다.

실시간 이벤트는 Redis Pub/Sub 알림이라 영구 재생하지 않는다. `Last-Event-ID` 기반 replay는
지원하지 않으며 재연결 후 `snapshot`을 최종 상태로 적용한다. 같은 이벤트가 중복되거나 이미
적용한 상태가 다시 올 수 있으므로 `requestId` 기준으로 멱등 갱신한다.

## SSE 연결 개수 제한

`USER`와 `ADMIN` 모두 계정당 전체 API 서버를 합산해 유효한 SSE 구독 최대 4개를 허용한다.
검색 동시 실행 2개와는 별도 제한이며, 완료한 대화를 보고 있는 탭도 SSE 구독 한도를 사용한다.
선택한 대화가 바뀌거나 화면을 떠나면 기존 연결을 `close()`하는 현재 흐름을 유지한다.

서버가 각 이벤트의 `id`로 보내는 `sse:<UUID>`는 불투명한 구독 식별자다. 요청 ID·상태는 기존
JSON payload를 사용하며 이벤트 ID를 분해하지 않는다. 네이티브 `EventSource`의 자동 재연결은
`Last-Event-ID`를 전달하므로 기존 구독을 새 인스턴스로 인계하고 추가 자리를 소비하지 않는다.
연결이 일시적으로 끊기거나 `server-restarting`을 받았다는 이유로 기존 객체를 닫고 새로 만들지 않는다.
이벤트 replay는 지원하지 않고 재연결 snapshot으로 상태를 복구한다.
최초 연결·새 객체·페이지 새로고침은 새 구독이다.

5번째 신규 연결의 응답:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/json
Retry-After: 45
```

```json
{
  "code": "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED",
  "message": "Too many live search connections. Close another tab and try again.",
  "details": {
    "maxConnections": 4,
    "retryAfterSeconds": 45
  }
}
```

대기 시간은 현재 점유의 가장 빠른 만료 시점 기준이며 연결이 계속 갱신되면 더 기다려야 할 수 있다.
계정의 다른 탭을 닫으면 해당 자리를 다시 사용할 수 있다. 끊긴 연결은 완료·오류 감지 시 반납하고,
API 프로세스가 갑자기 사라져 감지·반납하지 못한 점유도 마지막 갱신부터 기본 60초 후 만료된다.
오래된 emitter 하나의 전송·종료가 실패해도 해당 로컬 연결 제거, 지속 시간 기록, 점유 반납을 수행한
뒤 같은 Redis 이벤트를 받아야 하는 다른 구독으로 전달을 계속한다.

Redis 오류 시 `503 SSE_CONNECTION_REGISTRY_UNAVAILABLE`, 종료 중 또는 초기 소유권 상실 시
`503 SSE_CONNECTION_UNAVAILABLE`을 반환하며 두 응답도 `details.retryAfterSeconds`와
`Retry-After`를 포함한다. Redis 소유권 갱신에 실패한 연결은 닫는다.

네이티브 `EventSource.onerror`는 HTTP 상태나 JSON 오류 본문을 직접 노출하지 않는다.
스트림이 열렸던 연결의 단절은 자동 재연결을 유지하고, HTTP 429/503 등으로 `readyState`가
`CLOSED`가 된 경우에는 자동 재연결을 보장하지 않는다. 현재 프론트의 진행 중 검색 3초 polling을
유지하고, 사용자가 대화·화면을 다시 열면 새 구독을 시도할 수 있다.
추후 명시적인 SSE 재시도 UI를 추가한다면 대기 후 새 객체를 만드는 방식으로 처리하고
무한 즉시 재시도는 하지 않는다. 연결 오류를 검색 실패로 확정하거나 검색 요청을 다시 제출하지 않는다.

## 검색 상태 polling
```text
GET /api/v1/chart-search/requests/{requestId}
```

SSE 재연결 실패, 새로고침, 또는 특정 요청의 최종 상태 확인용 fallback으로 사용한다.

## Assistant 상태
검색 중:

```json
{
  "status": "RUNNING",
  "stage": "ANALYZING_IMAGE",
  "message": "Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": null,
  "resultSet": null
}
```

입력 패턴 준비 완료:

```json
{
  "status": "RUNNING",
  "stage": "INPUT_PATTERN_READY",
  "message": "Input chart pattern is ready. Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null
}
```

검색 완료:

```json
{
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "message": "Found 20 similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": {
    "status": "ok",
    "searchProfile": "fixed_window",
    "querySource": "image_extracted",
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "warnings": [],
    "missingFields": [],
    "query": {},
    "appliedOptions": {
      "filters": {
        "timeframeMode": "EXACT_TIMEFRAME",
        "symbolMode": "SAME_SYMBOL_ONLY",
        "assetScope": "SAME_ASSET_CLASS",
        "instrumentTypeScope": "SAME_INSTRUMENT_TYPE",
        "productFormScope": "SAME_PRODUCT_FORM"
      }
    },
    "results": [],
    "summary": {}
  }
}
```

검색 결과가 0건이어도 백엔드는 `SUCCEEDED`로 응답할 수 있다. 이 경우 `resultSet.resultCount == 0`이고 메시지는 `No similar historical chart windows were found.` 형태다.

추가 입력 필요:

```json
{
  "status": "NEEDS_INPUT",
  "stage": "INPUT_PATTERN_READY",
  "message": "Search needs additional chart metadata.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_NEEDS_INPUT",
  "errorMessage": "Missing chart metadata: symbol, interval"
}
```

실패:

```json
{
  "status": "FAILED",
  "stage": "FAILED",
  "message": null,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_ENGINE_UNAVAILABLE"
}
```

`FAILED`는 프론트에서 공개 `errorCode`를 현재 언어로 번역한다. 지원 코드는 `SEARCH_CAPACITY_EXCEEDED`, `SEARCH_ENGINE_UNAVAILABLE`, `SEARCH_ENGINE_TIMEOUT`, `IMAGE_ANALYSIS_FAILED`, `PATTERN_EXTRACTION_FAILED`, `INVALID_REQUEST`, `UNKNOWN_SEARCH_ERROR`다. 코드가 없거나 알 수 없으면 `UNKNOWN_SEARCH_ERROR`로 처리하고 백엔드 진단 문장은 렌더링하지 않는다. `SEARCH_CAPACITY_EXCEEDED`는 현재 검색 요청이 많으므로 잠시 후 다시 시도해 달라고 안내하되 검색을 자동 재제출하지 않는다.

## 프론트 규칙
```text
이미지 첨부 완료 후 전송 가능
요청 중 중복 전송 방지
POST 성공 후 메시지 재조회 또는 업데이트 구독
SSE connected 이후 snapshot을 requestId 기준으로 병합
server-restarting 또는 네트워크 오류 시 EventSource 자동 재연결 유지
재연결 후 snapshot을 최종 DB 상태로 취급
중복 chart-search 이벤트를 멱등 처리
RUNNING은 로딩으로 렌더링하되 inputPattern이 있으면 입력 패턴 카드를 먼저 표시
SUCCEEDED는 contentJson.inputPattern과 contentJson.resultSet 렌더링. 차트 이동은 result.chartTarget.listingId/timeframe/startTime/endTime 사용
NEEDS_INPUT은 inputPattern이 있으면 유지하고 보완 요청 메시지 렌더링
FAILED는 inputPattern이 있으면 유지하고 errorCode를 현재 언어로 번역하여 렌더링
알 수 없는 stage는 무시하고 status/inputPattern/resultSet 기준으로 렌더링
```

## 현재 백엔드 상태
구현됨:

```text
USER 메시지 저장
이미지 첨부 저장
thread soft delete와 활성 검색 취소
thread 제목 수정
thread/process 제한
chart_search_request 생성
ASSISTANT RUNNING 메시지 저장
백그라운드 검색엔진 progressive 호출 job
polling 상태 조회 API
SSE stream API
ASSISTANT를 INPUT_PATTERN_READY/SUCCEEDED/NEEDS_INPUT/FAILED로 업데이트
```

미구현:

```text
검색엔진 서버 장애/타임아웃 상세 매핑
```
