# 커뮤니티 백엔드 설계 및 구현

## 1. 범위

이 문서는 리치 텍스트 전환 이후의 실제 백엔드 구조를 설명한다.

- API 기준 경로: `/api/v1/community`
- 운영 정책: `COMMUNITY_POLICY_ko.md`
- 프론트 계약: `COMMUNITY_API_FRONTEND_INTEGRATION_ko.md`
- 구 `sourceLocale`, `translations`, 평문 게시글 DTO와 호환되지 않는다.

## 2. 계층 구조

| 계층 | 모듈·패키지 | 책임 |
|---|---|---|
| API | `weasel-api/.../community/api` | Controller, DTO, 커뮤니티 예외 응답 |
| Service | `weasel-api/.../community/service` | 트랜잭션, 권한, 검증, 응답 조립 |
| Storage | `weasel-api/.../community/storage` | 이미지 저장소 추상화와 로컬 구현 |
| Domain | `weasel-core/.../community/domain` | JPA 엔티티와 상태 전이 |
| Repository | `weasel-core/.../community/infra` | 조회, 잠금, 일괄 로딩 |
| Migration | `weasel-core/.../db/migration` | PostgreSQL 스키마와 제약 |

핵심 클래스는 다음과 같다.

- `CommunityService`: 게시글·댓글·반응 유스케이스
- `CommunityRichTextValidator`: JSON allowlist 검증과 일반 텍스트·첨부 UUID 추출
- `CommunityAttachmentService`: 임시 업로드와 게시글 연결 생명주기
- `CommunityResponseMapper`: 게시글·댓글 응답 일괄 조립
- `CommunityAuthorizationPolicy`: 작성자·관리자 권한

## 3. 데이터 모델

### 3.1 `community_post`

공통 메타데이터와 일반 사용자 게시글 본문을 저장한다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| `id` | bigint | 게시글 ID |
| `category` | varchar | `NOTICES`, `SUGGESTIONS`, `FREE` |
| `author_id` | bigint | 실제 인증 사용자 FK |
| `title` | varchar(160) nullable | 일반 글 제목, 공지는 `NULL` |
| `content_document` | jsonb nullable | 일반 글 리치 텍스트 원본, 공지는 `NULL` |
| `content_text` | text nullable | 서버 추출 평문, 공지는 `NULL` |
| `content_schema_version` | integer nullable | 일반 글은 `1`, 공지는 `NULL` |
| `is_pinned` | boolean | 공지 고정 여부 |
| 집계 컬럼 | bigint | 조회·댓글·좋아요·싫어요 수 |
| `deleted_at` | timestamptz nullable | soft delete 시각 |
| `version` | bigint | 낙관적 잠금 |

DB check constraint가 카테고리별 nullable 규칙과 일반 글 스키마 버전을 검증한다.

### 3.2 `community_notice_content`

운영자의 글 전용 locale 콘텐츠다.

- `post_id`: `community_post` FK
- `locale`: `ko`, `en`
- `title`
- `content_document jsonb`
- `content_text`
- `content_schema_version=1`
- `(post_id, locale)` unique

서비스가 공지 생성·수정 시 `ko`, `en` 두 값을 정확히 요구한다. 일반 게시글에는 이 테이블을
사용하지 않는다.

### 3.3 `community_comment`

댓글은 일반 문자열을 저장하며 locale 컬럼을 사용하지 않는다.

- `content`: 활성 댓글 문자열, 삭제 댓글은 `NULL`
- `edited_at`: 본문 수정 때만 설정
- `is_deleted`: 댓글 soft delete
- `parent_comment_id`, `depth`: 2단계 트리
- 반응 집계와 `version`

### 3.4 첨부와 반응

`community_post_attachment.post_id`가 이미지와 게시글을 연결한다. `post_id=NULL`은 임시
업로드다. 파일 바이너리는 로컬 저장소에 있고 DB에는 UUID, 업로더, 저장 키, MIME, 크기,
정렬 순서를 보관한다.

게시글에 첨부를 연결할 때는 대상 첨부 행을 UUID 순서로 `PESSIMISTIC_WRITE` 잠금 조회한다.
따라서 동일한 임시 첨부 UUID를 사용한 게시글 생성 요청이 동시에 들어와도 하나만 연결되고,
나중 요청은 커밋된 `post_id`를 확인한 뒤 `COMMUNITY_ATTACHMENT_IN_USE`로 거부된다. 여러
첨부를 항상 UUID 순서로 잠그는 이유는 요청별 배열 순서가 달라도 교착상태를 피하기 위해서다.

게시글·댓글 반응 테이블은 각각 `(target_id, user_id)` unique constraint를 가진다.

### 3.5 `community_post_bookmark`

사용자별 게시글 스크랩을 저장한다. `(post_id, user_id)` unique constraint로 중복 스크랩을
막고, `(user_id, created_at desc, id desc)` 인덱스로 마이페이지 스크랩 목록을 조회한다.

## 4. 커뮤니티 마이그레이션

개발 초기 단계의 커뮤니티 마이그레이션 `V16~V20`은
`V16__create_community_tables.sql` 하나로 통합했다. 신규 DB에서는 이 스크립트가 다음 최종
구조를 바로 생성한다.

- 일반 글 리치 텍스트 컬럼을 포함한 `community_post`
- 운영자 공지 locale 콘텐츠용 `community_notice_content`
- `edited_at`을 포함하고 locale 컬럼이 없는 `community_comment`
- 게시글·댓글 반응, 첨부, 관리자 감사 로그 테이블
- 첨부 파일 삭제 재시도용 `community_attachment_deletion_task`
- 이미지 한 개 최대 10MiB와 게시글당 정렬 순서 제약
- 최종 FK, check constraint, unique constraint와 조회 인덱스

구형 `community_post_translation`, `source_locale`, 평문 게시글 컬럼은 이 기준본에 존재하지
않는다. 기존 평문 구조의 하위 호환이나 데이터 변환 SQL도 포함하지 않는다.

2026-08-14 로컬 DB는 이미 `V16~V20`의 최종 스키마를 갖고 있었으므로 데이터를 유지한 채
Flyway 이력의 `V17~V20` 행을 제거하고 `V16` 체크섬을 통합본의 `1189105632`로 맞췄다.
신규 임시 DB에서 `V1~V16` 전체 적용과 JPA validate를 검증했다.

이 이력 정리는 아직 배포되지 않은 로컬 개발 DB에만 유효하다. 다른 공유·운영 DB에 기존
`V16~V20`이 적용된 이후에는 파일을 임의로 교체하지 말고 새 버전의 전진 마이그레이션을
추가해야 한다.

## 5. Entity 매핑

`CommunityPost`와 `CommunityNoticeContent`의 `JsonNode` 필드는 다음 방식으로 PostgreSQL
`jsonb`에 매핑한다.

```java
@JdbcTypeCode(SqlTypes.JSON)
@Column(name = "content_document", columnDefinition = "jsonb")
private JsonNode contentDocument;
```

`weasel-core`는 Jackson databind를 공개 의존성으로 사용한다. 서비스가 검증 결과의 deep
copy를 Entity에 전달하므로 요청 객체를 이후 변경해 저장값을 바꿀 수 없다.

## 6. 요청 모델

생성 요청은 다음 조건부 구조다.

- 일반 글: `title`, `contentDocument`, `contentSchemaVersion`, `attachmentIds`
- 공지: `noticeContents.ko`, `noticeContents.en`, `attachmentIds`
- 공지의 top-level 본문 필드는 `null` 또는 생략
- 일반 글의 `noticeContents`는 `null`, 생략 또는 빈 객체
- `attachmentIds`는 생성·수정 모두 필수 전체 목록이며 최대 5개

수정 요청에는 카테고리가 없다. 기존 게시글 카테고리에 따라 같은 조건부 본문 검증을 한다.

댓글 생성 요청은 `content`, `parentCommentId`만 가지며 locale을 받지 않는다.

## 7. 리치 텍스트 검증

`CommunityRichTextValidator`는 저장 전 다음 순서로 처리한다.

1. 제목과 `contentSchemaVersion` 검증
2. Jackson 직렬화 기준 UTF-8 JSON 크기 계산
3. root `doc`부터 모든 노드와 JSON 필드를 재귀 순회
4. 노드·mark·attrs allowlist 검증
5. 노드 수, 깊이와 표 크기 계산
6. 링크 URL 검증
7. text 노드를 순서대로 이어 `contentText` 생성
8. image 노드의 `attachmentId`를 UUID Set으로 추출
9. 일반 텍스트 길이와 빈 문서 검증
10. 검증된 JSON deep copy 반환

### 7.1 구조 제한

| 제한 | 값 |
|---|---:|
| JSON UTF-8 크기 | 262,144 bytes |
| 추출 평문 | 10,000자 |
| 노드 수 | 2,000 |
| 중첩 깊이 | 20 |
| 표 행 | 50 |
| 표 열 | 행마다 20 |
| schema version | 1 |

### 7.2 허용 노드 관계

| 노드 | 허용 하위 노드 | attrs |
|---|---|---|
| `doc` | 모든 block 노드 | 없음 |
| `paragraph` | `text`, `image` | `textAlign?` |
| `heading` | `text`, `image` | `level`, `textAlign?` |
| `bulletList` | `listItem` | 없음 |
| `orderedList` | `listItem` | `start?` |
| `listItem`, `blockquote` | block 노드 | 없음 |
| `horizontalRule` | 없음 | 없음 |
| `table` | `tableRow` | 없음 |
| `tableRow` | `tableHeader`, `tableCell` | 없음 |
| `tableHeader`, `tableCell` | block 노드 | 없음 |
| `image` | 없음 | `attachmentId`, `alt?`, `title?`, `width?`, `height?` |
| `text` | 없음 | `text`, `marks?` |

block 노드는 paragraph, heading, bulletList, orderedList, blockquote, horizontalRule, table,
image다.

### 7.3 허용 mark

| mark | attrs |
|---|---|
| `bold`, `italic`, `underline`, `strike` | 없음 |
| `fontSize` | `size` |
| `textColor` | `color` |
| `backgroundColor` | `color` |
| `link` | `href` |

정확한 값 allowlist는 프론트 연동 문서에 고정한다. 정의하지 않은 `style`, `class`, `src`,
HTML 문자열 같은 필드는 `COMMUNITY_INVALID_RICH_TEXT`로 거부한다.

## 8. 이미지 참조 검증

리치 텍스트 검증기가 추출한 이미지 UUID의 합집합은 요청 `attachmentIds`의 부분집합이어야
한다. 공지는 한국어·영어 문서의 UUID를 합쳐 검증한다.

이후 `CommunityAttachmentService`가 다음을 검증한다.

- 최대 5개와 중복 ID
- 실제 파일 크기 합계 10MiB
- 인증 사용자가 업로드했는지
- 다른 게시글에 이미 연결되었는지
- DB에 존재하는지

본문 밖 갤러리 첨부를 허용하기 위해 `attachmentIds`가 문서 UUID와 정확히 같을 필요는 없다.

## 9. 생성·수정 트랜잭션

### 일반 글 생성

카테고리·권한 → 리치 텍스트 → 본문 이미지 참조 → Post 저장 → 첨부 연결 → 응답 조립
순서로 한 트랜잭션에서 처리한다. `contentText`는 요청 DTO에 존재하지 않는다.

### 공지 생성

관리자 권한과 정확한 `ko`, `en` 키를 검증한 뒤 본문 없는 `community_post`와 locale 콘텐츠
두 행을 저장한다.

### 수정

게시글을 비관적 잠금으로 조회하고 작성자 또는 관리자 권한을 검사한다. 일반 글은 Post 본문을
교체하고 공지는 기존 locale 콘텐츠를 삭제·flush한 뒤 `ko`, `en`을 다시 저장한다.
`attachmentIds`는 전체 목록으로 교체한다.

## 10. 응답 조립

목록과 상세 응답을 분리한다. 목록은 `CommunityPostSummaryProjection`으로 본문 JSON을
조회하지 않고 `CommunityPostSummaryResponse`를 반환한다. 첨부 상세는 조회하지 않고 게시글별
집계 쿼리로 `imageAttachmentCount`만 반환한다. 상세에서만 공지 본문 JSON과 첨부, 현재 사용자
반응을 조회한다.

- 목록 일반 글: top-level `title`, `contentText`
- 목록 공지: `noticeContents.ko/en`에 `title`, `contentText`만 제공
- 상세 일반 글: top-level `title`, `contentDocument`, `contentText`, `contentSchemaVersion`
- 상세 공지: 위 네 필드는 `null`, 전체 `noticeContents.ko/en` 제공
- `isAuthor`: 인증 사용자와 실제 작성자 ID 비교, 비로그인은 `false`
- `myReaction`: 비로그인은 `null`
- `isBookmarked`: 인증 사용자의 스크랩 여부, 비로그인은 `false`
- 마이페이지 글 목록의 `isDeleted`와 댓글 목록의 `isDeleted`, `isPostDeleted`로 soft delete 상태 제공
- 모든 bigint ID는 JSON 문자열

## 11. 인증·예외·삭제

GET은 공개, 변경 요청은 OAuth2 인증이 필요하다. 작성자와 관리자 역할은 세션에서 결정한다.

커뮤니티 오류 형식은 `code`, `message`, `fieldErrors`, `traceId`이며 리치 텍스트 검증 실패
코드는 `COMMUNITY_INVALID_RICH_TEXT`다.

Spring Boot 4의 HTTP JSON 변환기와 애플리케이션의 JSON 노드 타입은 모두 Jackson 3
(`tools.jackson`)을 사용한다. Hibernate `jsonb`도
`Jackson3JsonFormatMapper`를 명시적으로 사용한다. Flyway가 내부 구현용으로 가져오는 Jackson 2
databind/core는 애플리케이션 DTO, Entity, Service에서 사용하지 않는다. 두 세대의 `JsonNode`를
섞으면 요청 바인딩 실패나 `contentDocument`가 Jackson 내부 속성으로 직렬화되는 문제가 생길
수 있다.

댓글 수정·삭제는 부모 게시글을 먼저 비관적 잠금으로 조회하고 활성 상태를 확인한 뒤 댓글을 잠근다.
게시글 삭제와 동일한 `게시글 → 댓글` 잠금 순서를 사용한다. 부모 게시글이 삭제됐으면
`404 COMMUNITY_POST_NOT_FOUND`로 거절하고 댓글 본문과 개수를 변경하지 않는다.

게시글과 댓글은 soft delete한다. 게시글 편집에서 제외된 이미지는 첨부 행과 같은 트랜잭션에서
`community_attachment_deletion_task`에 삭제 작업을 남긴다. 커밋 후 실제 파일 삭제를 시도하고,
실패하면 1분 간격으로 두 번 더 재시도한다. 최초 시도를 포함해 세 번 실패하면 작업을
`DEAD` 상태로 보존하며 자동 재시도하지 않는다. 관리자 변경 작업은 감사 로그에 기록한다.

조회 수는 게시글 엔티티를 읽어 비관적 잠금으로 증가시키지 않는다. 별도 트랜잭션의 원자적
`UPDATE view_count = view_count + 1` 쿼리를 사용해 잠금 보유 시간을 최소화한다.

`CommunityService`는 API 호환용 facade이며 실제 책임은 `CommunityPostService`,
`CommunityCommentService`, `CommunityReactionService`, `CommunityBookmarkService`,
`CommunityMyActivityService`, `CommunityPostContentService`로 분리한다.

## 12. 설정

```properties
spring.servlet.multipart.max-file-size=10MB
spring.servlet.multipart.max-request-size=42MB

app.community.attachment-storage.type=local
app.community.attachment-storage.local.base-path=storage
app.community.attachment-storage.max-image-bytes=10485760
app.community.attachment-storage.deletion-retry-interval-millis=60000
app.community.attachment-storage.deletion-retry-batch-size=100
app.community.attachment-storage.cleanup-batch-size=500
app.community.attachment-storage.max-total-image-bytes=10485760
app.community.attachment-storage.cleanup-cron=0 0 4 * * *
app.community.attachment-storage.cleanup-zone=Asia/Seoul
```

게시글에 연결되지 않은 채 24시간이 지난 첨부는 매일 04:00에 최대 500개씩 정리한다. 검색
복구, 삭제 재시도, 미사용 첨부 정리는 PostgreSQL `shedlock` 테이블을 사용해 여러 API
인스턴스 중 하나에서만 실행한다. 삭제 재시도 작업은 DB의
`community_attachment_deletion_task`에 `PENDING` 또는 `DEAD` 상태로 저장한다.

스크랩 테이블과 마이페이지 활동 조회 인덱스는 사용자 프로필 스키마와 함께
`V33__add_profile_and_community_activity.sql` 통합 마이그레이션으로 추가한다.

## 13. 테스트 범위

- 허용 JSON에서 평문·이미지 UUID 추출
- 임의 style, iframe/unknown node, javascript 링크 거부
- 잘못된 schema version 거부
- 일반 글에서 공지 locale 콘텐츠 거부
- 공지 `ko`, `en` 별도 저장
- 본문 image UUID가 `attachmentIds`에 없으면 거부
- 첨부 개수·합계 크기·소유권·hard delete
- 작성자·관리자 권한과 응답 `isAuthor`
- 댓글 문자열·soft delete·`editedAt`
- 반응 동시성
- 스크랩 멱등 처리와 마이페이지 활동 목록 페이지 조회
- 삭제된 글·댓글의 마이페이지 상태 응답
- 신규 DB에서 통합 V16 Flyway 적용과 JPA `jsonb` validate
- 실제 Spring MVC JSON 변환기를 통과한 생성 요청·응답의 `contentDocument` 구조

## 14. 현재 한계

- Redis rate limit과 조회 중복 방지는 아직 없다.
- 일반 JSON 요청은 아직 역직렬화 전에 크기를 제한하지 않는다. 배포 전 해야 할 작업:
  1. Nginx 등 리버스 프록시에서 게시글 생성·수정 JSON 요청을 약 1MiB로 제한한다.
  2. 백엔드에 실제 읽은 바이트 수를 제한하는 request wrapper/filter를 추가한다.
  3. Jackson `StreamReadConstraints`로 중첩 깊이와 단일 문자열 길이를 제한한다.
  4. 기존 256KiB 리치 텍스트 검증은 파싱 후 정책 검증으로 계속 유지한다.
- 리치 텍스트 schema version은 1만 지원한다.
- 로컬 이미지 저장소만 구현되어 있다.
- 검색과 신고 기능은 아직 `contentText`를 사용하지 않는다.
