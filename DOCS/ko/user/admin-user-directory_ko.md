# 관리자 사용자 통계·목록 API

사용자 통계, 이용 횟수 조회와 거래일지 entitlement 대상 선택을 위한 조회 전용 계약이다. 로그인한 `ADMIN`만 호출할 수 있으며 미인증은 `401`, 일반 사용자는 `403`이다.

## 전체 사용자 통계

`GET /api/v1/admin/users/statistics`

```json
{
  "asOf": "2026-09-28T03:00:00Z",
  "loginUserCountLast7Days": 12,
  "loginUserCountLast30Days": 25,
  "newUserCountLast7Days": 4,
  "totalUserCount": 100
}
```

- `asOf`는 서버 조회 기준 시각이다. 최근 7일·30일은 이 시각에서 거슬러 올라간 기간이며 양쪽 경계를 포함한다. 미래의 로그인·가입 시각은 기간 집계에서 제외한다.
- 로그인 통계는 `last_login_at` 기준의 중복 없는 계정 수다. 페이지 방문이나 로그인 세션 유지 중의 활동을 기록하지 않으므로 화면에서는 **최근 로그인 유저**로 표시한다. 최근 활동 시각 기록은 제공하지 않는다.
- 신규 유저는 `created_at`이 최근 7일 이내인 계정이다.
- 전체 통계와 목록은 동일하게 `user_account` 전체를 대상으로 한다. 관리자, 테스트 계정, `DORMANT | SUSPENDED | DELETED` 계정도 포함하며 목록 검색 조건은 전체 통계에 영향을 주지 않는다.
- 시각 응답은 UTC ISO 8601이다. 사용자 테이블의 timezone 없는 timestamp는 UTC로 해석한다.

## 사용자 목록

`GET /api/v1/admin/users?query=&page=1&size=20`

- `query`는 선택값이다. 앞뒤 공백을 제거하며 빈 값은 전체 사용자 목록이다.
- `lastLoginFrom`, `lastLoginTo`는 선택적인 마지막 로그인 기간 필터다. UTC `Z` 또는 명시적 offset이 있는 ISO 8601 시각을 받으며 양쪽 경계를 포함한다.
- 두 시각을 생략하면 기존 전체 목록이다. 시작만 전달하면 끝은 서버 조회 시각으로 정하고, 끝만 전달하면 시작 제한 없이 조회한다. 시작이 끝보다 늦으면 `400 ADMIN_USER_INVALID_REQUEST`다. offset 없는 시각이나 잘못된 형식도 같은 오류 코드로 거절한다.
- 검색 대상은 이메일, 닉네임, 이름이고 대소문자를 구분하지 않는 부분 일치다.
- `%`, `_`, `\`는 SQL wildcard가 아니라 사용자가 입력한 문자 그대로 검색한다.
- `page`는 1부터 시작하고 `size`는 1~100이다.
- 정렬은 `user_account.id DESC`로 고정한다. 범위를 벗어난 page는 빈 `items`와 동일한 합계 metadata를 반환한다.
- 응답은 사용자 식별 정보, 상태·가입/로그인 시각, 요금제와 이용 횟수를 포함한다. Google subject, 전화번호, 사진 URL과 인증 정보는 반환하지 않는다.

최근 7일 로그인 유저의 전체 목록은 통계 응답의 `asOf`를 끝 시각으로, 그보다 정확히 7일 전을 시작 시각으로 전달한다. 최근 30일도 같은 방식이다.

```text
GET /api/v1/admin/users?lastLoginFrom=2026-09-21T03:00:00Z&lastLoginTo=2026-09-28T03:00:00Z&page=1&size=20
```

검색어와 기간은 AND 조건으로 함께 적용된다. `items`, `totalItems`, `totalPages`, `hasPrevious`, `hasNext`는 모두 필터가 적용된 목록 기준이다. 페이지를 이동해도 같은 시작·끝 시각을 유지하고, 필터를 변경하면 첫 페이지부터 조회한다. 현재 페이지만 프론트에서 걸러내거나 전체 계정 페이지를 모두 수집하지 않는다.

고정한 시각은 기간 기준을 맞추며 DB의 과거 스냅샷을 보존하지는 않는다. 조회 사이에 계정의 마지막 로그인 시각이 갱신되면 이전 통계 수와 달라질 수 있으므로 목록의 전체 건수는 해당 응답의 `totalItems`를 사용한다.

```json
{
  "items": [{
    "userId": 7,
    "email": "user@example.com",
    "nickname": "nickname",
    "name": "Kim",
    "role": "USER",
    "searchAccountTier": "PAID",
    "effectiveJournalTier": "FREE",
    "status": "ACTIVE",
    "createdAt": "2026-09-21T03:00:00Z",
    "lastLoginAt": "2026-09-28T03:00:00Z",
    "searchRequestCount": 11,
    "communityPostCount": 2,
    "communityCommentCount": 3
  }],
  "page": 1,
  "size": 20,
  "totalItems": 1,
  "totalPages": 1,
  "hasPrevious": false,
  "hasNext": false
}
```

`searchAccountTier`는 기존 검색 기능의 `UserAccountTierService`가 계산하는 `FREE | PAID`다. `effectiveJournalTier`는 별도 `TradingJournalPolicyService`가 계산하는 `FREE | PAID`이며 `ADMIN` 역할과 거래일지 entitlement를 반영한다. 두 등급은 서로 변환하거나 결합하지 않는다.

- `status`: `ACTIVE | DORMANT | SUSPENDED | DELETED`.
- `createdAt`, `lastLoginAt`: 가입 시각과 마지막 Google 로그인 시각. 목록 조회로 갱신하지 않는다.
- `searchRequestCount`: 해당 계정의 저장된 검색 요청 누적 수다. 성공·실패·취소 등 모든 상태를 포함하고 삭제된 채팅방의 검색 기록도 포함한다. 요청 저장 전에 거절된 호출, 결과 조회·SSE 호출은 세지 않는다.
- `communityPostCount`: `deleted_at IS NULL`인 작성 게시글 수. 카테고리 전체를 포함한다.
- `communityCommentCount`: 삭제되지 않은 작성 댓글·대댓글 수. 삭제된 게시글에 달린 댓글도 제외한다.
- 이용 이력이 없으면 각 횟수는 `0`이다. 로그인 기간 필터는 대상 계정을 선택하는 조건이다. 검색·게시글·댓글 횟수는 해당 계정의 현재 남아 있는 전체 기록을 세며 로그인 기간에 한정하지 않는다.

## 조회 비용

유저 페이지를 먼저 확정한 뒤 해당 계정 ID만 대상으로 검색·커뮤니티 횟수와 두 요금제를 일괄 조회한다. 빈 페이지는 후속 조회를 하지 않는다. 게시글·댓글·검색 원본을 직접 다중 JOIN하지 않아 집계 중복을 피하며, 회원 수에 비례하는 개별 요금제 조회를 하지 않는다.

전체 통계는 사용자 테이블의 단일 집계 쿼리이고 캐시를 사용하지 않는다. 이용 횟수순 정렬과 전체 계정 활동 집계는 제공하지 않는다. 활동 이력이 늘어나면 페이지 내 계정들의 원본 기록을 세는 비용도 증가하므로 별도 누적 집계 도입은 실제 조회량과 실행 계획을 기준으로 판단한다.

잘못된 page/size/파라미터 형식은 `400 ADMIN_USER_INVALID_REQUEST`다. 인증 오류는 기존 관리자 계약인 `ADMIN_AUTHENTICATION_REQUIRED`, 권한 오류는 `ADMIN_PERMISSION_REQUIRED`를 사용한다.
