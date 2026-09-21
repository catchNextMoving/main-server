# 관리자 사용자 선택 API

관리자 화면에서 거래일지 entitlement 대상 사용자를 안전하게 선택하기 위한 조회 전용 계약이다. 로그인한 `ADMIN`만 호출할 수 있으며 미인증은 `401`, 일반 사용자는 `403`이다.

## 사용자 목록

`GET /api/v1/admin/users?query=&page=1&size=20`

- `query`는 선택값이다. 앞뒤 공백을 제거하며 빈 값은 전체 사용자 목록이다.
- 검색 대상은 이메일, 닉네임, 이름이고 대소문자를 구분하지 않는 부분 일치다.
- `%`, `_`, `\`는 SQL wildcard가 아니라 사용자가 입력한 문자 그대로 검색한다.
- `page`는 1부터 시작하고 `size`는 1~100이다.
- 정렬은 `user_account.id DESC`로 고정한다. 범위를 벗어난 page는 빈 `items`와 동일한 합계 metadata를 반환한다.
- 응답은 대상 식별에 필요한 이메일·닉네임·이름·역할만 포함한다. Google subject, 전화번호, 사진 URL과 인증 정보는 반환하지 않는다.

```json
{
  "items": [{
    "userId": 7,
    "email": "user@example.com",
    "nickname": "nickname",
    "name": "Kim",
    "role": "USER",
    "searchAccountTier": "PAID",
    "effectiveJournalTier": "FREE"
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

잘못된 page/size/파라미터 형식은 `400 ADMIN_USER_INVALID_REQUEST`다. 인증 오류는 기존 관리자 계약인 `ADMIN_AUTHENTICATION_REQUIRED`, 권한 오류는 `ADMIN_PERMISSION_REQUIRED`를 사용한다.
