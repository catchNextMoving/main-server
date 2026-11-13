# 채팅 이력과 첨부 이미지

## 목적
차트 분석 화면은 ChatGPT처럼 동작한다.

- 좌측에는 사용자의 과거 분석 세션 목록을 최신순으로 표시한다.
- 우측에는 선택한 세션의 메시지 타임라인을 표시한다.
- 사용자는 텍스트와 차트 이미지를 함께 전송할 수 있다.
- 사용자가 다른 페이지로 이동했다가 돌아와도 세션, 메시지, 첨부 이미지를 다시 조회할 수 있어야 한다.

## 저장 모델

```text
chat_thread
```

대화 세션 하나를 의미한다. 좌측 검색 이력 목록의 한 칸에 해당한다.

주요 필드:

```text
id
user_id
title
status
message_count
last_message_preview
last_message_at
created_at
updated_at
```

```text
chat_message
```

세션 안의 메시지 하나를 의미한다. 사용자 메시지, assistant 응답, system/tool 메시지를 모두 담을 수 있다.

주요 필드:

```text
id
thread_id
user_id
role
content
content_json
created_at
```

API 응답에는 파생 필드 `userTurnIndex`도 포함된다. thread 안의 `USER` 메시지 기준 1부터 시작하는 순번이며, 별도 DB 컬럼으로 저장하지 않는다.

```text
chat_attachment
```

메시지에 연결된 첨부 이미지 메타데이터다. 이미지 바이너리는 DB에 저장하지 않는다.

주요 필드:

```text
id
message_id
type
storage_provider
storage_key
original_filename
mime_type
file_size_bytes
width
height
sha256
metadata_json
created_at
```

## 첨부 저장 정책
- 개발과 온프레미스 운영 환경 모두 로컬 파일 시스템에 이미지를 저장한다.
- 운영 파일은 애플리케이션 컨테이너 내부가 아니라 호스트 SSD의 영속 경로에 저장한다.
- 블루/그린 API 컨테이너는 같은 호스트 경로를 마운트해야 한다.
- DB에는 `storage_provider`, `storage_key`, 파일 크기, 이미지 크기, sha256 같은 메타데이터만 저장한다.
- 프론트는 저장소 종류를 직접 알 필요 없이 `contentUrl`을 사용해 이미지를 조회한다.
- 메시지의 각 첨부 응답은 사용자가 업로드한 원본 파일명을 `originalFilename`으로 제공한다.
- 운영 파일 경로는 DB와 별도로 정기 백업하고 복구를 검증한다.

## 전송 흐름
이미지는 텍스트와 별도로 먼저 업로드하지 않는다.

사용자가 보내기를 누르면 텍스트와 이미지 파일을 같은 `multipart/form-data` 요청으로 전송한다.

새 세션:

```text
POST /api/v1/chat/threads
Content-Type: multipart/form-data
```

필드:

```text
title optional
content optional
contentJson optional application/json part
images optional file[]
```

기존 세션에 메시지 추가:

```text
POST /api/v1/chat/threads/{threadId}/messages
Content-Type: multipart/form-data
```

필드:

```text
content optional
contentJson optional application/json part
images optional file[]
```

`content`와 `images`가 모두 비어 있으면 요청은 거절한다.

## 동시 요청과 목록 미리보기

동일 사용자의 채팅 쓰기는 사용자 행 잠금으로 직렬화하여 세션 40개·세션당 사용자 메시지 40개 제한을 검사한다.
메시지 추가와 제목 수정은 세션 행도 잠근 뒤 현재 상태를 읽는다. 삭제는 검색 요청을 취소한 후 세션 상태만 갱신하며,
검색 작업과 같은 `검색 요청 → 세션` 잠금 순서를 유지한다.
검색 진행·완료는 해당 assistant 메시지가 여전히 세션의 마지막 메시지일 때만 목록 미리보기를 바꾼다.
늦은 검색 응답은 새 사용자 메시지의 미리보기·시각, 메시지 수 또는 삭제 상태를 덮어쓰지 않는다.

## 세션 제목 수정
사용자는 자신이 소유한 삭제되지 않은 세션의 제목을 수정할 수 있다.

```text
PATCH /api/v1/chat/threads/{threadId}
Content-Type: application/json
```

```json
{
  "title": "새 분석 제목"
}
```

제목은 앞뒤 공백과 연속 공백을 정리한 뒤 저장하며, 비어 있거나 120자를 초과하면
`400 CHAT_INVALID_REQUEST`를 반환한다. 성공 응답은 갱신된 `ChatThreadResponse`다.
다른 사용자의 세션 또는 삭제된 세션은 존재 여부를 노출하지 않고 `404 CHAT_THREAD_NOT_FOUND`를 반환한다.

## 세션 삭제
사용자가 소유한 세션을 삭제하면 `chat_thread`는 `DELETED`로 soft delete하고, 같은 transaction에서
연결된 `PENDING` / `RUNNING` 검색 요청을 `CANCELLED`로 전환한다. 대기 중인 검색은 시작하지 않으며,
실행 중인 검색은 현재 검색엔진 HTTP 호출이 반환된 뒤 다음 단계와 결과 저장을 중단한다.

DB commit 이후 `display` / `preview` 파일과 취소된 대기 검색의 `analysis` 임시 파일을 삭제한다.
실행 중이던 검색의 `analysis` 파일은 job 종료 경로에서 삭제한다. 파일 삭제 실패는 사용자 응답에
노출하지 않고 서버 `WARN` 로그에 기록하며, 세션 삭제 응답은 `204 No Content`를 유지한다.

## 조회 흐름
좌측 세션 목록:

```text
GET /api/v1/chat/threads?beforeLastMessageAt={epochSeconds}&beforeThreadId={id}&limit={limit}
```

정렬:

```text
date_trunc('second', last_message_at) desc, id desc
```

커서와 동일하게 마지막 메시지 시각을 초 단위로 비교하며, 같은 초의 세션은 ID 내림차순으로 정렬한다.

우측 메시지 타임라인:

```text
GET /api/v1/chat/threads/{threadId}/messages?beforeMessageId={messageId}&limit={limit}
```

DB 조회는 최신 메시지부터 가져오지만, 응답은 화면 렌더링이 쉽도록 시간 오름차순으로 반환한다.
각 메시지 응답에는 `userTurnIndex`가 포함된다. thread 안의 `USER` 메시지 기준 1부터 시작하는 순번이며, USER가 아닌 메시지는 `null`이다.

첨부 이미지 조회:

```text
GET /api/v1/chat/attachments/{attachmentId}/content
```

## 프론트와 백엔드 책임
프론트 책임:

- 이미지 첨부 처리 중에는 보내기 버튼을 비활성화한다.
- 이미지 preview 생성과 파일 선택 상태를 관리한다.
- 전송 중 중복 클릭을 막는다.
- `multipart/form-data`로 텍스트와 이미지 파일을 함께 보낸다.

백엔드 책임:

- 전송된 파일이 실제 이미지인지 검증한다.
- 이미지 저장 실패 시 메시지를 생성하지 않는다.
- 메시지와 첨부 메타데이터를 같은 DB transaction 안에서 저장한다.
- DB 저장 실패 시 이미 저장된 파일은 best-effort로 삭제한다.
- 사용자는 자기 소유 thread/message/attachment만 조회할 수 있다.

## 다음 연결 작업
- 분석 요청은 이후 `chart_search_request`를 만들어 `thread_id`, `user_message_id`, `assistant_message_id`와 연결한다.
- 분석 결과는 `ASSISTANT` role 메시지로 저장한다.
- 온프레미스 배포 구성에서 두 API 컨테이너가 같은 SSD 저장 경로를 사용하는지 검증한다.
