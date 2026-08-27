# 커뮤니티 API 및 프론트 연동 명세

## 1. Breaking change

리치 텍스트 전환으로 기존 게시글 API 계약을 폐기한다.

제거된 게시글 필드:

- `sourceLocale`
- `translations`
- `translationStatus`
- `isOriginal`
- 평문 `content`

일반 글은 top-level 리치 텍스트 필드를 사용하고 운영자의 글만 `noticeContents.ko/en`을
사용한다. 댓글 요청에서도 `sourceLocale`을 제거한다.

기준 경로는 `/api/v1/community`다. 변경 요청은 `credentials: 'include'`가 필요하다. 공개
GET도 credentials를 포함하면 `myReaction`, `isBookmarked`, `isAuthor`가 현재 사용자 기준으로 채워진다.

## 2. 공통 TypeScript 타입

```ts
type CommunityCategory = 'notices' | 'suggestions' | 'free'

type RichTextDocument = {
  type: 'doc'
  content: RichTextNode[]
}

type RichTextMark =
  | { type: 'bold' | 'italic' | 'underline' | 'strike' }
  | { type: 'fontSize'; attrs: { size: AllowedFontSize } }
  | { type: 'textColor'; attrs: { color: AllowedTextColor } }
  | { type: 'backgroundColor'; attrs: { color: AllowedBackgroundColor } }
  | { type: 'link'; attrs: { href: string } }

type CommunityNoticeContent = {
  title: string
  contentDocument: RichTextDocument
  contentText: string
  contentSchemaVersion: 1
}

type CommunityImageAttachment = {
  id: string
  fileName: string
  url: string
  contentType: 'image/jpeg' | 'image/png' | 'image/webp'
  size: number
  sortOrder: number
}

type CommunityPost = {
  id: string
  category: CommunityCategory
  author: CommunityAuthor
  title: string | null
  contentDocument: RichTextDocument | null
  contentText: string | null
  contentSchemaVersion: 1 | null
  noticeContents: Partial<Record<'ko' | 'en', CommunityNoticeContent>>
  createdAt: string
  updatedAt: string
  viewCount: number
  commentCount: number
  likeCount: number
  dislikeCount: number
  myReaction: 'like' | 'dislike' | null
  isBookmarked: boolean
  isAuthor: boolean
  isPinned: boolean
  imageAttachments: CommunityImageAttachment[]
}

type CommunityNoticeSummary = {
  title: string
  contentText: string
}

type CommunityPostSummary = {
  id: string
  category: CommunityCategory
  author: CommunityAuthor
  title: string | null
  contentText: string | null
  noticeContents: Partial<Record<'ko' | 'en', CommunityNoticeSummary>>
  createdAt: string
  updatedAt: string
  viewCount: number
  commentCount: number
  imageAttachmentCount: number
  likeCount: number
  dislikeCount: number
  myReaction: 'like' | 'dislike' | null
  isBookmarked: boolean
  isAuthor: boolean
  isPinned: boolean
  isDeleted: boolean
}

type CommunityComment = {
  id: string
  postId: string
  postCategory: CommunityCategory
  parentCommentId: string | null
  depth: 0 | 1
  author: CommunityAuthor
  content: string | null
  createdAt: string
  editedAt: string | null
  likeCount: number
  dislikeCount: number
  myReaction: 'like' | 'dislike' | null
  isAuthor: boolean
  isDeleted: boolean
  isPostDeleted: boolean
}
```

## 3. 리치 텍스트 JSON schema version 1

서버는 아래에 없는 필드를 모두 거부한다. HTML 문자열 또는 임의 attrs를 추가하면 안 된다.

### 3.1 기본 문서

```json
{
  "type": "doc",
  "content": [
    {
      "type": "paragraph",
      "content": [
        { "type": "text", "text": "본문" }
      ]
    }
  ]
}
```

### 3.2 노드 정의

| type | 필수 필드 | 선택 필드 | 허용 content |
|---|---|---|---|
| `doc` | `content` | 없음 | block 노드 |
| `paragraph` | 없음 | `attrs.textAlign`, `content` | `text`, `image` |
| `heading` | `attrs.level` | `attrs.textAlign`, `content` | `text`, `image` |
| `text` | `text` | `marks` | 없음 |
| `bulletList` | `content` | 없음 | `listItem` |
| `orderedList` | `content` | `attrs.start` | `listItem` |
| `listItem` | `content` | 없음 | block 노드 |
| `blockquote` | `content` | 없음 | block 노드 |
| `horizontalRule` | 없음 | 없음 | 없음 |
| `table` | `content` | 없음 | `tableRow` |
| `tableRow` | `content` | 없음 | `tableHeader`, `tableCell` |
| `tableHeader` | `content` | 없음 | block 노드 |
| `tableCell` | `content` | 없음 | block 노드 |
| `image` | `attrs.attachmentId` | `attrs.alt`, `attrs.title`, `attrs.width`, `attrs.height` | 없음 |

block 노드는 `paragraph`, `heading`, `bulletList`, `orderedList`, `blockquote`,
`horizontalRule`, `table`, `image`다.

`heading.attrs.level`은 1~6, `orderedList.attrs.start`는 1~999다.
`image.attrs.alt`, `image.attrs.title`은 각각 최대 300자다.
이미지 크기를 지정할 때 `image.attrs.width`와 `image.attrs.height`를 함께 보낸다. 두 값은 정수이며
너비는 80~1600px, 높이는 60~1200px 범위다. 둘 다 생략하면 원본 비율로 표시한다.

`textAlign` allowlist:

```ts
type TextAlign = 'left' | 'center' | 'right' | 'justify'
```

### 3.3 mark 정의

```json
{
  "type": "text",
  "text": "서식 텍스트",
  "marks": [
    { "type": "bold" },
    { "type": "fontSize", "attrs": { "size": "20px" } },
    { "type": "textColor", "attrs": { "color": "#2563eb" } }
  ]
}
```

attrs 없는 mark:

```ts
type SimpleMark = 'bold' | 'italic' | 'underline' | 'strike'
```

글씨 크기 allowlist:

```ts
type AllowedFontSize =
  | '12px' | '14px' | '16px' | '18px'
  | '20px' | '24px' | '28px' | '32px'
```

글자색 allowlist:

```ts
type AllowedTextColor =
  | '#000000' | '#374151' | '#6b7280' | '#ffffff'
  | '#dc2626' | '#ea580c' | '#ca8a04' | '#16a34a'
  | '#2563eb' | '#7c3aed' | '#db2777'
```

배경색 allowlist:

```ts
type AllowedBackgroundColor =
  | '#fef2f2' | '#fff7ed' | '#fefce8' | '#f0fdf4'
  | '#eff6ff' | '#f5f3ff' | '#fdf2f8' | '#f3f4f6'
  | '#ffffff'
```

링크:

```json
{ "type": "link", "attrs": { "href": "https://example.com/path" } }
```

host를 포함한 절대 `http`, `https` URL만 허용한다. `javascript:`, `data:`, 상대 URL은
거부되며 URL은 최대 2,048자다.

### 3.4 이미지

이미지를 먼저 임시 업로드하고 반환된 UUID를 문서에 넣는다.

```json
{
  "type": "image",
  "attrs": {
    "attachmentId": "d5233a11-a97e-4937-bba0-f7ec470e77de",
    "alt": "차트 이미지",
    "title": "선택 설명"
  }
}
```

`src`, 외부 URL, data URL은 허용하지 않는다. 이 UUID는 게시글 요청의 `attachmentIds`에도
반드시 포함한다.

### 3.5 목록·인용·표 예시

```json
{
  "type": "doc",
  "content": [
    {
      "type": "bulletList",
      "content": [
        {
          "type": "listItem",
          "content": [
            { "type": "paragraph", "content": [{ "type": "text", "text": "항목" }] }
          ]
        }
      ]
    },
    {
      "type": "blockquote",
      "content": [
        { "type": "paragraph", "content": [{ "type": "text", "text": "인용" }] }
      ]
    },
    {
      "type": "table",
      "content": [
        {
          "type": "tableRow",
          "content": [
            {
              "type": "tableHeader",
              "content": [{ "type": "paragraph", "content": [{ "type": "text", "text": "제목" }] }]
            },
            {
              "type": "tableCell",
              "content": [{ "type": "paragraph", "content": [{ "type": "text", "text": "값" }] }]
            }
          ]
        }
      ]
    }
  ]
}
```

표 셀 병합과 너비 attrs는 schema version 1에서 지원하지 않는다.

### 3.6 문서 제한

- UTF-8 JSON 최대 256KiB
- 추출 평문 최대 10,000자
- 최대 2,000노드
- 최대 깊이 20
- 표 최대 50행 × 20열
- 문서에는 텍스트 또는 이미지가 하나 이상 필요
- `contentSchemaVersion`은 `1`

## 4. 게시글 API

### 4.1 목록

```http
GET /api/v1/community/posts?category=free&page=1&size=15
```

- `category`: `notices`, `suggestions`, `free`; 기본 `free`
- `page`: 1-based
- `size`: 공지 최대 10, 나머지 최대 15
- 빈 목록의 `totalPages`는 `0`
- 삭제된 게시글 제외
- `items`는 상세용 `CommunityPost`가 아니라 `CommunityPostSummary`다.
- 목록에는 `contentDocument`, `contentSchemaVersion`, `imageAttachments`가 포함되지 않는다.
- 목록은 첨부 상세 대신 `imageAttachmentCount`만 반환한다.
- `imageAttachmentCount > 0`이면 프론트 목록에서 이미지 첨부 아이콘을 표시한다.
- `commentCount === 0`이면 프론트 목록에서 댓글 수 뱃지를 표시하지 않는다.
- 일반 글 미리보기는 top-level `contentText`, 공지는 현재 locale의
  `noticeContents[locale].contentText`를 사용한다.

```json
{
  "items": [
    {
      "id": "1",
      "category": "free",
      "author": { "id": "7", "name": "작성자", "role": "member" },
      "title": "게시글 제목",
      "contentText": "본문 미리보기",
      "noticeContents": {},
      "createdAt": "2026-08-14T00:00:00Z",
      "updatedAt": "2026-08-14T00:00:00Z",
      "viewCount": 10,
      "commentCount": 2,
      "imageAttachmentCount": 1,
      "likeCount": 3,
      "dislikeCount": 0,
      "myReaction": null,
      "isAuthor": false,
      "isPinned": false
    }
  ],
  "page": 1,
  "pageSize": 15,
  "totalItems": 1,
  "totalPages": 1
}
```

### 4.2 상세과 수정 초기 데이터

```http
GET /api/v1/community/posts/{postId}
GET /api/v1/community/posts/{postId}/edit
```

첫 API는 조회 수를 1 증가시킨다. `/edit`은 작성자 또는 관리자가 가능하고 조회 수를 증가시키지
않는다.

### 4.3 일반 게시글 생성

```http
POST /api/v1/community/posts
Content-Type: application/json
```

```json
{
  "category": "free",
  "title": "게시글 제목",
  "contentDocument": {
    "type": "doc",
    "content": [
      {
        "type": "paragraph",
        "content": [{ "type": "text", "text": "본문" }]
      }
    ]
  },
  "contentSchemaVersion": 1,
  "attachmentIds": []
}
```

`contentText`, 작성자와 locale은 보내지 않는다.

일반 게시글 응답 핵심 필드:

```json
{
  "id": "1",
  "category": "free",
  "title": "게시글 제목",
  "contentDocument": {
    "type": "doc",
    "content": [
      { "type": "paragraph", "content": [{ "type": "text", "text": "본문" }] }
    ]
  },
  "contentText": "본문",
  "contentSchemaVersion": 1,
  "noticeContents": {}
}
```

### 4.4 운영자의 글 생성

관리자만 가능하고 `ko`, `en`을 정확히 모두 보낸다.

```json
{
  "category": "notices",
  "noticeContents": {
    "ko": {
      "title": "공지",
      "contentDocument": {
        "type": "doc",
        "content": [{ "type": "paragraph", "content": [{ "type": "text", "text": "내용" }] }]
      },
      "contentSchemaVersion": 1
    },
    "en": {
      "title": "Notice",
      "contentDocument": {
        "type": "doc",
        "content": [{ "type": "paragraph", "content": [{ "type": "text", "text": "Content" }] }]
      },
      "contentSchemaVersion": 1
    }
  },
  "attachmentIds": []
}
```

공지 응답은 top-level `title`, `contentDocument`, `contentText`, `contentSchemaVersion`이
`null`이고 `noticeContents.ko/en`에 서버 추출 `contentText`까지 포함한다.

### 4.5 수정·삭제·고정

```http
PATCH  /api/v1/community/posts/{postId}
DELETE /api/v1/community/posts/{postId}
PATCH  /api/v1/community/posts/{postId}/pin
```

- PATCH에는 `category`를 보내지 않는다.
- 일반 글과 공지는 생성 때와 같은 조건부 본문 구조를 사용한다.
- `attachmentIds`는 수정 후 유지할 전체 첨부 UUID 배열이며 필수다.
- 작성자 또는 관리자가 수정·삭제할 수 있다.
- 삭제는 soft delete다.
- 고정은 관리자와 공지에만 허용한다.

고정 요청:

```json
{ "isPinned": true }
```

### 4.6 반응

```http
PUT    /api/v1/community/posts/{postId}/reaction
DELETE /api/v1/community/posts/{postId}/reaction
```

```json
{ "reaction": "like" }
```

같은 값을 다시 PUT하면 취소한다. 공지 게시글에는 반응할 수 없다.

### 4.7 스크랩

```http
PUT    /api/v1/community/posts/{postId}/bookmark
DELETE /api/v1/community/posts/{postId}/bookmark
```

PUT과 DELETE는 멱등이다. PUT 성공 응답은 `isBookmarked=true`인 `CommunityPost`이며,
DELETE 성공은 `204 No Content`다. 삭제된 글도 마이페이지 스크랩 목록에서 해제할 수 있다.

## 5. 댓글 API

```http
GET  /api/v1/community/posts/{postId}/comments
POST /api/v1/community/posts/{postId}/comments
```

```json
{
  "content": "댓글 내용",
  "parentCommentId": null
}
```

댓글 요청에 `sourceLocale`, `postId`, 작성자와 depth를 보내지 않는다.

```http
PATCH  /api/v1/community/comments/{commentId}
DELETE /api/v1/community/comments/{commentId}
PUT    /api/v1/community/comments/{commentId}/reaction
DELETE /api/v1/community/comments/{commentId}/reaction
```

수정 요청:

```json
{ "content": "수정한 댓글" }
```

- `editedAt !== null`: `수정됨` 표시
- `isAuthor && !isDeleted`: 수정·삭제 버튼 표시
- 삭제 댓글은 `content=null`, `isDeleted=true`
- 서버가 수정·삭제 권한을 다시 검증

## 6. 마이페이지 커뮤니티 활동 API

모든 API는 로그인 세션과 `credentials: 'include'`가 필요하다. `page`는 1부터 시작하고
`size` 기본값은 10, 최대값은 50이다. 마이페이지 화면에서는 페이지당 10개를 요청한다.

```http
GET /api/v1/community/me/posts?page=1&size=10
GET /api/v1/community/me/comments?page=1&size=10
GET /api/v1/community/me/liked-posts?page=1&size=10
GET /api/v1/community/me/liked-comments?page=1&size=10
GET /api/v1/community/me/bookmarked-posts?page=1&size=10
```

글 목록은 `CommunityPostListResponse`, 댓글 목록은 같은 페이지 필드를 가진
`CommunityCommentListResponse`를 반환한다.

```ts
type CommunityCommentListResponse = {
  items: CommunityComment[]
  page: number
  pageSize: number
  totalItems: number
  totalPages: number
}
```

마이페이지 활동 목록에는 soft delete된 항목도 남는다.

- `CommunityPostSummary.isDeleted=true`: `title`, `contentText`가 `null`이고 첨부 수가 0이므로 `삭제된 글입니다` 표시
- `CommunityComment.isDeleted=true`: `content=null`이며 `삭제된 댓글입니다` 표시
- `CommunityComment.isPostDeleted=true`: 원글 이동을 막고 `삭제된 글입니다` 상태 표시

작성 글·댓글은 작성 시각 최신순, 좋아요 목록은 반응 갱신 최신순, 스크랩 목록은 스크랩 최신순이다.

작성한 댓글과 좋아요한 댓글은 `isPostDeleted=false`일 때 다음 주소로 이동한다.

```ts
const commentUrl = `/community/${comment.postCategory}/${comment.postId}#comment-${comment.id}`
```

상세 화면은 각 댓글 요소에 ``id={`comment-${comment.id}`}``를 지정하고, 비동기 댓글 조회가
끝난 뒤 URL hash 대상에 `scrollIntoView()`와 포커스를 적용한다. `isPostDeleted=true`이면 링크를
표시하지 않는다.

## 7. 이미지 API

```http
POST /api/v1/community/attachments/images
Content-Type: multipart/form-data
```

폼 필드 이름은 `file`이다.

```json
{
  "id": "d5233a11-a97e-4937-bba0-f7ec470e77de",
  "fileName": "chart.webp",
  "url": "/api/v1/community/attachments/images/d5233a11-a97e-4937-bba0-f7ec470e77de/content",
  "contentType": "image/webp",
  "size": 123456,
  "sortOrder": 0
}
```

```http
DELETE /api/v1/community/attachments/images/{attachmentId}
GET    /api/v1/community/attachments/images/{attachmentId}/content
```

- 최대 5개, 합계 10MiB
- 개별 파일 최대 10MiB
- JPEG, PNG, WebP
- 글 생성 실패 시 프론트는 새 임시 업로드를 DELETE
- 기존 첨부 제거는 PATCH의 전체 `attachmentIds`에서 해당 ID를 제외

## 8. 오류 응답

```json
{
  "code": "COMMUNITY_INVALID_RICH_TEXT",
  "message": "게시글 본문 형식을 확인해 주세요.",
  "fieldErrors": [
    {
      "field": "contentDocument.content[0].attrs.style",
      "reason": "허용되지 않은 필드입니다."
    }
  ],
  "traceId": "request-id"
}
```

주요 상태 코드는 400, 401, 403, 404, 409, 413, 415다. `X-Request-Id` 헤더와 응답
`traceId`는 같다.

## 9. 프론트 변경 체크리스트

### `src/lib/api/community.ts`

- `sourceLocale`, `translations`, 평문 content 타입 제거
- `RichTextDocument`, 노드·mark 타입 추가
- 일반 글 top-level 콘텐츠와 공지 `noticeContents` 조건부 타입 적용
- 생성·수정의 `attachmentIds` 필수화
- 댓글 생성의 `sourceLocale` 제거
- 응답의 `contentText`는 읽기 전용으로 취급
- 스크랩 PUT/DELETE와 마이페이지 활동 목록 API 5종 추가
- `isBookmarked`, `isDeleted`, `isPostDeleted`에 따른 UI 상태 처리

### `src/pages/CommunityWritePage.tsx`

- textarea를 schema version 1을 출력하는 리치 텍스트 편집기로 교체
- 일반 글은 편집기 하나, 공지는 ko/en 편집기 두 개
- 이미지 업로드 후 UUID 기반 image 노드 삽입
- 제출 시 본문 image UUID가 전체 `attachmentIds`에 포함되도록 유지
- 서버 allowlist와 같은 크기·색상 옵션만 UI에 제공
- 선택한 이미지의 오른쪽·아래쪽·우하단 핸들을 드래그해 가로·세로·대각선 크기를 조절하고
  결과를 `attrs.width`, `attrs.height`에 저장
- 등록·수정 실패 시 `fieldErrors`의 첫 검증 사유를 우선 표시하고, 서버 오류에는
  `traceId`를 함께 표시해 운영 로그와 연결

### 목록·상세 렌더링

- 일반 글은 top-level 콘텐츠 사용
- 공지는 현재 UI locale의 `noticeContents[locale]` 사용
- 목록 미리보기는 `contentText` 사용
- 상세는 JSON 노드 renderer 사용
- HTML 변환 후 `dangerouslySetInnerHTML` 사용 금지
- 링크에 안전한 `rel="noopener noreferrer"` 적용
- image 노드는 `imageAttachments`에서 UUID가 같은 항목의 `url`을 찾아 렌더링

## 10. 운영 설정과 현재 한계

```properties
app.community.attachment-storage.type=local
app.community.attachment-storage.local.base-path=storage
app.community.attachment-storage.max-image-bytes=10485760
app.community.attachment-storage.max-total-image-bytes=10485760
app.community.attachment-storage.deletion-retry-interval-millis=60000
app.community.attachment-storage.deletion-retry-batch-size=100
app.community.attachment-storage.cleanup-batch-size=500
app.community.attachment-storage.cleanup-cron=0 0 4 * * *
app.community.attachment-storage.cleanup-zone=Asia/Seoul
```

파일 삭제는 커밋 직후 즉시 시도한다. 실패하면 1분 간격으로 두 번 더 시도하고, 총 세 번
실패한 작업은 `DEAD` 상태로 보존한다. 게시글에 연결되지 않은 채 24시간이 지난 첨부는 매일
04:00에 정리한다.

현재 Redis rate limit과 조회 수 중복 방지는 구현되지 않았다. 운영 이미지는 온프레미스 호스트
SSD의 영속 경로를 사용하고, 블루/그린 API 컨테이너가 같은 경로를 마운트해야 한다.

배포 전 인프라·백엔드 TODO:

- Nginx 등 리버스 프록시에서 게시글 생성·수정 `application/json` 요청을 약 1MiB로 제한
- 백엔드 request filter에서도 실제 입력 스트림 바이트 수를 제한하여 chunked 요청과 프록시
  우회 방어
- Jackson 최대 중첩 깊이·문자열 길이 제한
- `spring.servlet.multipart.*` 설정은 이미지 multipart용이며 게시글 JSON 제한을 대신하지 않음
