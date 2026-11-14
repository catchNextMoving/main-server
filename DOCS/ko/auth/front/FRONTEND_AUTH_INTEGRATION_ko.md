# FRONTEND_AUTH_INTEGRATION

## 목적
프론트엔드에서 Google 로그인, 현재 사용자 조회, 로그아웃을 연동하기 위해 알아야 할 백엔드 인증 정보를 정리한다.

현재 백엔드는 JWT가 아니라 **Spring Security 세션 쿠키 기반 OAuth2 로그인**을 사용한다.

## 인증 방식 요약
- 로그인 provider: Google OAuth2
- 로그인 방식: 백엔드 OAuth2 redirect flow
- 인증 상태 유지: HttpOnly `WEASEL_SESSION` 쿠키, 서버 측 세션 데이터는 Redis 저장
- 상태 변경 요청 보호: `XSRF-TOKEN` 쿠키와 `X-XSRF-TOKEN` 헤더
- 프론트는 로그인 시작 시 백엔드 로그인 URL로 브라우저를 이동시킨다.
- 로그인 후 프론트는 `/api/v1/auth/me`를 호출해 현재 로그인 사용자를 확인한다.
- 로그아웃은 `/api/v1/auth/logout`으로 요청한다.

## CSRF 토큰 처리
백엔드는 Spring Security의 SPA CSRF 보호를 사용한다. `GET`, `HEAD`, `OPTIONS` 같은 안전한
요청을 보내면 JavaScript에서 읽을 수 있는 `XSRF-TOKEN` 쿠키가 발급된다. `POST`, `PUT`,
`PATCH`, `DELETE` 요청은 이 쿠키 값을 `X-XSRF-TOKEN` 헤더로 함께 보내야 한다.

```ts
function csrfToken(): string {
  const value = document.cookie
    .split("; ")
    .find((cookie) => cookie.startsWith("XSRF-TOKEN="))
    ?.split("=")[1];

  if (!value) throw new Error("CSRF token is not available");
  return decodeURIComponent(value);
}
```

앱 최초 진입과 Google 로그인 완료 후에는 먼저 `GET /api/v1/auth/me` 또는
`GET /api/v1/public/ping`을 호출해 최신 쿠키를 받는다. 인증 성공과 로그아웃 성공 시 기존
CSRF 토큰은 폐기되므로 그 다음 상태 변경 요청 전에도 안전한 GET 요청을 한 번 수행한다.

이 방식은 프론트와 API를 같은 호스트에서 서비스하는 현재 구성을 기준으로 한다. 운영에서는
Nginx가 `/api`, `/oauth2`, `/login`을 같은 origin으로 프록시하는 구성을 유지한다.

## 로그인 시작 URL
프론트 로그인 버튼 클릭 시 브라우저를 아래 URL로 이동시킨다.

```text
GET {BACKEND_BASE_URL}/oauth2/authorization/google
```

예시:

```ts
window.location.href = `${BACKEND_BASE_URL}/oauth2/authorization/google`;
```

## Google OAuth Redirect URI
Google Cloud Console에는 백엔드 callback URL을 등록해야 한다.

로컬 예시:

```text
http://localhost:8080/login/oauth2/code/google
```

운영 예시:

```text
https://{BACKEND_DOMAIN}/login/oauth2/code/google
```

주의: 이 URL은 프론트 URL이 아니라 백엔드 URL이다.

## 로그인 성공 후 프론트 이동 경로
백엔드는 Google 로그인 성공 후 아래 프론트 경로로 redirect한다.

```text
{FRONTEND_BASE_URL}/auth/callback
```

로컬 기본값:

```text
http://localhost:5173/auth/callback
```

프론트에서는 `/auth/callback` 페이지에서 현재 사용자 조회 API를 호출하면 된다.

## 현재 사용자 조회 API
로그인 상태 확인 및 사용자 정보 조회용 API다.

```text
GET {BACKEND_BASE_URL}/api/v1/auth/me
```

세션 쿠키 기반이므로 반드시 credentials 옵션을 포함해야 한다.

유효한 로그인 세션이 없으면 컨트롤러가 본문 없는 `401 Unauthorized`를 반환한다.
이 조회는 로그인 화면으로 리다이렉트하지 않으며, 프로필 변경 요청은 계속 인증이 필요하다.

fetch 예시:

```ts
const response = await fetch(`${BACKEND_BASE_URL}/api/v1/auth/me`, {
  credentials: "include",
});
```

axios 예시:

```ts
const response = await axios.get(`${BACKEND_BASE_URL}/api/v1/auth/me`, {
  withCredentials: true,
});
```

## `/api/v1/auth/me` 응답
현재 응답 DTO:

```json
{
  "provider": "google",
  "sub": "google-user-sub",
  "userId": 1,
  "email": "user@example.com",
  "emailVerified": true,
  "nickname": "user",
  "name": "User Name",
  "picture": "https://...",
  "phoneNumber": "+821012345678",
  "nicknameChangedAt": "2026-08-26T00:00:00Z",
  "nicknameChangeAvailableAt": "2026-09-02T00:00:00Z",
  "role": "user",
  "accountTier": "FREE",
  "status": "active",
  "tokenBalance": 0,
  "identityVerified": false
}
```

필드 설명:
- `provider`: 로그인 제공자. 현재는 `google`.
- `sub`: Google OAuth 고유 사용자 ID.
- `userId`: 서비스 내부 사용자 ID.
- `email`: 사용자 이메일.
- `emailVerified`: Google 기준 이메일 인증 여부.
- `nickname`: 서비스에서 표시할 닉네임. 최초 가입 시 이메일의 `@` 앞부분이다.
- `name`: Google 프로필 이름.
- `picture`: Google 프로필 이미지 URL.
- `phoneNumber`: KG이니시스 결제용 비인증 연락처. 미입력 시 `null`, 입력 후에는 E.164 형식이다.
- `nicknameChangedAt`: 마지막 사용자 닉네임 변경 시각. 아직 변경하지 않았다면 `null`.
- `nicknameChangeAvailableAt`: 다음 닉네임 변경 가능 시각. 즉시 변경 가능하면 `null`.
- `role`: 소문자 사용자 권한.
- `accountTier`: 대문자 `FREE` / `PAID` 이용 등급. 구독 이용 권한에서 계산하며 역할·토큰 잔액과 독립적이다. `PATCH /api/v1/auth/me` 응답에도 포함되지만 수정 가능한 필드는 아니다.
- `status`: 소문자 계정 상태.
- `tokenBalance`: 현재 검색 토큰 잔액.
- `identityVerified`: 본인인증 완료 여부.

## 마이페이지 프로필 수정

```text
PATCH /api/v1/auth/me
Content-Type: application/json
```

`nickname`, `phoneNumber` 중 수정할 필드만 전송하며 적어도 하나는 필요하다.

```json
{
  "nickname": "chart master",
  "phoneNumber": "+1 (415) 555-2671"
}
```

- 닉네임은 내부 공백을 허용하고 공백 정리 후 1~15자이며, 대소문자를 구분하지 않고 중복될 수 없다. 마지막 변경 후 7일이 지나야 다시 변경할 수 있다.
- 같은 닉네임을 다시 보내는 것은 변경으로 계산하지 않는다.
- 전화번호는 국가별 번호 체계상 유효한 전 세계 번호를 허용한다. `+1 (415) 555-2671`, `0044 20 7946 0958`처럼 국가번호가 포함된 표기를 보내면 응답은 E.164 형식인 `+14155552671`, `+442079460958`로 정규화된다.
- 기존 국내 입력 호환을 위해 `010-1234-5678`도 `+821012345678`로 변환한다. 그 외 국가의 로컬 번호는 국가를 추측할 수 없으므로 국가번호가 필요하다.
- 이 전화번호는 결제 연락처이며 본인인증 완료를 의미하지 않는다.
- 성공 응답은 갱신된 `/api/v1/auth/me` 응답과 같다.
- 변경 제한 중에는 `409 NICKNAME_CHANGE_COOLDOWN`과 `details.availableAt`을 반환한다.
- 이미 사용 중인 닉네임은 `409 NICKNAME_ALREADY_EXISTS`를 반환하며 변경 주기를 소비하지 않는다.
- 잘못된 입력은 `400 INVALID_PROFILE_REQUEST`다.

## 로그아웃 API
프론트 로그아웃 버튼 클릭 시 아래 API를 호출한다.

```text
POST {BACKEND_BASE_URL}/api/v1/auth/logout
```

fetch 예시:

```ts
await fetch(`${BACKEND_BASE_URL}/api/v1/auth/logout`, {
  method: "POST",
  credentials: "include",
  headers: {
    "X-XSRF-TOKEN": csrfToken(),
  },
});
```

axios 예시:

```ts
await axios.post(`${BACKEND_BASE_URL}/api/v1/auth/logout`, null, {
  withCredentials: true,
  headers: {
    "X-XSRF-TOKEN": csrfToken(),
  },
});
```

로그아웃 성공 시 백엔드는 `204 No Content`를 반환한다. 프론트는 응답 성공 후 자체적으로 로그인 전 화면 또는 메인 화면으로 이동한다.

현재 백엔드 로그아웃은 `POST` 기준이다. 브라우저 이동 방식까지 지원하려면 `GET` 로그아웃 허용 여부를 별도로 결정해야 한다.

## 프론트 권장 흐름
앱 최초 진입:

```text
GET /api/v1/auth/me
200 -> 로그인 상태
401 또는 인증 실패 -> 비로그인 상태
```

로그인 버튼 클릭:

```text
window.location.href = "{BACKEND_BASE_URL}/oauth2/authorization/google"
```

로그인 성공 후 `/auth/callback` 진입:

```text
GET /api/v1/auth/me
200 -> 사용자 상태 저장 후 메인 화면 이동
실패 -> 로그인 화면 또는 에러 화면 이동
```

로그아웃 버튼 클릭:

```text
POST /api/v1/auth/logout
성공 -> 프론트 로그인 전 화면 또는 메인 화면으로 이동
```

로그아웃을 포함한 모든 상태 변경 요청은 `X-XSRF-TOKEN` 헤더를 포함해야 한다. PortOne 외부
웹훅만 CSRF 검사 대상에서 제외되며, 웹훅 서명 검증은 계속 적용한다.

## CORS / 쿠키 주의사항
프론트와 백엔드 origin이 다르면 credentials 설정이 필요하다.

로컬 예:
- 프론트: `http://localhost:5173`
- 백엔드: `http://localhost:8080`

프론트 요청에는 반드시 다음이 필요하다.

fetch:

```ts
credentials: "include"
```

axios:

```ts
withCredentials: true
```

백엔드는 현재 `app.frontend.base-url`에 설정된 origin만 CORS 허용한다.

## 백엔드 관련 환경값
로컬 백엔드 기본 프론트 URL:

```properties
FRONTEND_LOCAL_BASE_URL=http://localhost:5173
```

운영 백엔드 프론트 URL:

```properties
FRONTEND_BASE_URL=https://{FRONTEND_DOMAIN}
```

프론트의 `BACKEND_BASE_URL`은 백엔드 서버 주소로 설정한다.

로컬 예:

```text
BACKEND_BASE_URL=http://localhost:8080
```

프론트 응답 파싱은 향후 알 수 없는 필드가 추가되어도 깨지지 않도록 작성하는 것을 권장한다.
