# FRONTEND_AUTH_INTEGRATION

## Purpose
Document the backend authentication details needed by the frontend for Google login, current-user lookup, and logout.

The backend currently uses **Spring Security session-cookie based OAuth2 login**, not JWT.

## Auth Summary
- Login provider: Google OAuth2.
- Login flow: backend OAuth2 redirect flow.
- Auth state: HttpOnly `WEASEL_SESSION` cookie with server-side session data stored in Redis.
- State-changing request protection: `XSRF-TOKEN` cookie and `X-XSRF-TOKEN` header.
- The frontend starts login by moving the browser to the backend login URL.
- After login, the frontend calls `/api/v1/auth/me` to resolve the current user.
- Logout is requested through `/api/v1/auth/logout`.

## CSRF Token Handling
The backend uses Spring Security's SPA CSRF protection. A safe request such as `GET`, `HEAD`, or
`OPTIONS` issues an `XSRF-TOKEN` cookie that JavaScript can read. Every `POST`, `PUT`, `PATCH`, and
`DELETE` request must copy that cookie value into the `X-XSRF-TOKEN` request header.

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

On initial application load and after Google authentication, call `GET /api/v1/auth/me` or
`GET /api/v1/public/ping` first to receive a fresh cookie. Authentication success and logout clear
the previous CSRF token, so perform another safe GET before the next state-changing request.

This contract assumes that the frontend and API are served through the same host. Production Nginx
should continue to proxy `/api`, `/oauth2`, and `/login` through the same origin.

## Login Start URL
When the frontend login button is clicked, move the browser to:

```text
GET {BACKEND_BASE_URL}/oauth2/authorization/google
```

Example:

```ts
window.location.href = `${BACKEND_BASE_URL}/oauth2/authorization/google`;
```

## Google OAuth Redirect URI
Register the backend callback URL in Google Cloud Console.

Local example:

```text
http://localhost:8080/login/oauth2/code/google
```

Production example:

```text
https://{BACKEND_DOMAIN}/login/oauth2/code/google
```

This URL is the backend URL, not the frontend URL.

## Frontend Route After Login
After Google login succeeds, the backend redirects to:

```text
{FRONTEND_BASE_URL}/auth/callback
```

Local default:

```text
http://localhost:5173/auth/callback
```

The frontend should call the current-user API from the `/auth/callback` page.

## Current User API
Use this API to check login state and fetch user information:

```text
GET {BACKEND_BASE_URL}/api/v1/auth/me
```

Without a valid login session, the controller returns `401 Unauthorized` with an empty body.
This lookup does not redirect to a login page; profile updates still require authentication.

Because auth is session-cookie based, requests must include credentials.

fetch example:

```ts
const response = await fetch(`${BACKEND_BASE_URL}/api/v1/auth/me`, {
  credentials: "include",
});
```

axios example:

```ts
const response = await axios.get(`${BACKEND_BASE_URL}/api/v1/auth/me`, {
  withCredentials: true,
});
```

## `/api/v1/auth/me` Response
Current response DTO:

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

Fields:
- `provider`: login provider. Currently `google`.
- `sub`: Google OAuth stable user ID.
- `userId`: internal service user ID.
- `email`: user email.
- `emailVerified`: whether Google marks the email as verified.
- `nickname`: service display nickname. It defaults to the part of the email before `@` at signup.
- `name`: Google profile name.
- `picture`: Google profile image URL.
- `phoneNumber`: unverified KG Inicis payment contact. It is `null` until entered and E.164 afterward.
- `nicknameChangedAt`: latest user-initiated nickname change, or `null` before the first change.
- `nicknameChangeAvailableAt`: next allowed nickname-change time, or `null` when it is immediately available.
- `role`: lowercase user role.
- `accountTier`: uppercase `FREE` / `PAID`, derived from subscription access independently of role and token balance. Also returned by `PATCH /api/v1/auth/me`; it is not an editable profile field.
- `status`: lowercase account status.
- `tokenBalance`: current search token balance.
- `identityVerified`: whether identity verification has been completed.

## Update My-Page Profile

```text
PATCH /api/v1/auth/me
Content-Type: application/json
```

Send at least one field and omit fields that are not being changed.

```json
{
  "nickname": "chart master",
  "phoneNumber": "+1 (415) 555-2671"
}
```

- A normalized nickname may contain internal spaces, must contain 1 to 15 characters, and must be unique without regard to letter case. It can be changed once every seven days.
- Submitting the current nickname does not consume the change window.
- International numbers valid under their country's numbering plan are accepted. Inputs such as `+1 (415) 555-2671` and `0044 20 7946 0958` are normalized to E.164 as `+14155552671` and `+442079460958`.
- Korean `010-1234-5678` remains supported and becomes `+821012345678`. Other local numbers require a country code because the backend cannot safely infer their country.
- The phone number is payment contact data and does not prove phone ownership.
- Success returns the updated `/api/v1/auth/me` response.
- A cooldown violation returns `409 NICKNAME_CHANGE_COOLDOWN` with `details.availableAt`.
- A nickname already in use returns `409 NICKNAME_ALREADY_EXISTS` and does not consume the change window.
- Invalid input returns `400 INVALID_PROFILE_REQUEST`.

## Logout API
When the frontend logout button is clicked, call:

```text
POST {BACKEND_BASE_URL}/api/v1/auth/logout
```

fetch example:

```ts
await fetch(`${BACKEND_BASE_URL}/api/v1/auth/logout`, {
  method: "POST",
  credentials: "include",
  headers: {
    "X-XSRF-TOKEN": csrfToken(),
  },
});
```

axios example:

```ts
await axios.post(`${BACKEND_BASE_URL}/api/v1/auth/logout`, null, {
  withCredentials: true,
  headers: {
    "X-XSRF-TOKEN": csrfToken(),
  },
});
```

On success, the backend returns `204 No Content`. The frontend should navigate to the logged-out screen or main screen after the successful response.

The backend logout route is currently `POST` only. Supporting browser navigation for logout would require a separate decision about allowing `GET` logout.

## Recommended Frontend Flow
On app entry:

```text
GET /api/v1/auth/me
200 -> logged in
401 or auth failure -> logged out
```

When login button is clicked:

```text
window.location.href = "{BACKEND_BASE_URL}/oauth2/authorization/google"
```

After entering `/auth/callback`:

```text
GET /api/v1/auth/me
200 -> store user state and move to the main screen
failure -> move to login or error screen
```

When logout button is clicked:

```text
POST /api/v1/auth/logout
success -> move to the logged-out screen or main screen
```

Every state-changing request, including logout, must include the `X-XSRF-TOKEN` header. Only the
external PortOne webhook is excluded from CSRF validation; its webhook signature validation remains
required.

## CORS / Cookie Notes
If frontend and backend origins differ, credentialed requests are required.

Local example:
- Frontend: `http://localhost:5173`
- Backend: `http://localhost:8080`

Frontend requests must include:

fetch:

```ts
credentials: "include"
```

axios:

```ts
withCredentials: true
```

The backend currently allows CORS only from the origin configured by `app.frontend.base-url`.

## Backend Environment Values
Local backend default frontend URL:

```properties
FRONTEND_LOCAL_BASE_URL=http://localhost:5173
```

Production backend frontend URL:

```properties
FRONTEND_BASE_URL=https://{FRONTEND_DOMAIN}
```

Frontend `BACKEND_BASE_URL` should point to the backend server.

Local example:

```text
BACKEND_BASE_URL=http://localhost:8080
```

Frontend parsing should tolerate unknown response fields.
