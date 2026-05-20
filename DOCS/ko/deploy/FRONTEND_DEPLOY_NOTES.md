# 프론트 자동배포 참고사항

이 문서는 프론트 프로젝트에서 자동배포를 구성할 때 알아야 할 백엔드 연동 정보를 정리한다.

현재 프론트는 Next.js가 아니라 다음 구조다.

```text
React + TypeScript + Vite
```

따라서 운영 배포 시 별도 Node 프론트 서버를 띄우지 않고, Vite 빌드 결과물인 `dist`를 Nginx가 정적 파일로 서빙하면 된다.

## 1. 추천 배포 구조

서버 1대에서 프론트와 백엔드를 같이 운영한다.

```text
사용자
  -> Nginx
      -> React dist 정적 파일
      -> /api, /oauth2, /login 요청은 Spring Boot로 reverse proxy

Spring Boot
  -> localhost:8080
```

예상 운영 URL:

```text
https://www.catchnexttrading.com
```

## 2. 프론트 파일 배포 위치

프론트 GitHub Actions는 `npm run build` 후 생성되는 `dist`를 서버에 업로드하면 된다.

추천 경로:

```text
/home/ubuntu/catchnext-frontend
```

또는 Nginx 관례 경로:

```text
/var/www/catchnexttrading
```

초기 배포는 `/home/ubuntu/catchnext-frontend`가 더 단순하다.

## 3. 프론트 API 호출 방식

운영에서는 같은 도메인에서 프론트와 백엔드를 제공할 예정이므로, 프론트는 API를 상대경로로 호출하는 것이 좋다.

권장:

```text
/api/v1/...
```

예:

```ts
fetch('/api/v1/auth/me', {
  credentials: 'include',
});
```

로그인 시작 URL:

```text
/oauth2/authorization/google
```

예:

```ts
window.location.href = '/oauth2/authorization/google';
```

로그아웃:

```ts
fetch('/api/v1/auth/logout', {
  method: 'POST',
  credentials: 'include',
});
```

## 4. Vite 환경변수

프론트에서 API base URL을 환경변수로 둔다면 운영에서는 빈 값 또는 같은 origin 기준이 좋다.

예:

```text
VITE_API_BASE_URL=
```

코드 예:

```ts
const API_BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '';
```

호출 예:

```ts
fetch(`${API_BASE_URL}/api/v1/auth/me`, {
  credentials: 'include',
});
```

같은 도메인 구조에서는 운영 API base URL을 `https://api...`처럼 별도 도메인으로 두지 않는 편이 CORS와 쿠키 관리가 단순하다.

## 5. Nginx에서 백엔드로 프록시해야 하는 경로

Nginx 설정에서 아래 경로들은 Spring Boot로 넘겨야 한다.

```text
/api/
/oauth2/
/login/
```

백엔드 위치:

```text
http://127.0.0.1:8080
```

PortOne 웹훅도 아래 경로로 들어올 예정이므로 `/api/` 프록시에 포함된다.

```text
/api/v1/payments/portone/webhook
```

## 6. SPA 라우팅 처리

Vite React SPA이므로 Nginx는 프론트 라우팅을 위해 존재하지 않는 정적 경로를 `index.html`로 돌려야 한다.

예:

```nginx
location / {
    try_files $uri $uri/ /index.html;
}
```

단, 이 설정보다 `/api/`, `/oauth2/`, `/login/` 프록시 location이 먼저 매칭되도록 구성해야 한다.

## 7. 백엔드 env와 맞춰야 하는 값

백엔드 GitHub Secret `WEASEL_PROD_ENV` 안에는 다음 값이 들어간다.

```properties
FRONTEND_BASE_URL=https://www.catchnexttrading.com
```

이 값은 실제 프론트 운영 도메인과 정확히 같아야 한다.

예:

```properties
FRONTEND_BASE_URL=https://www.catchnexttrading.com
```

## 8. Google OAuth 설정

Google Cloud Console에 등록할 운영 redirect URI:

```text
https://www.catchnexttrading.com/login/oauth2/code/google
```

프론트 로그인 버튼은 이 URL을 직접 호출하지 않고, 로그인 시작 URL로 이동시키면 된다.

```text
https://www.catchnexttrading.com/oauth2/authorization/google
```

같은 도메인 기준으로는:

```text
/oauth2/authorization/google
```

## 9. 프론트 GitHub Actions가 할 일

프론트 repo의 자동배포 workflow는 대략 다음 순서면 된다.

```text
main push 또는 merge
  -> npm ci
  -> npm run build
  -> dist 업로드
  -> 서버의 프론트 배포 경로 교체
  -> sudo systemctl reload nginx
```

필요할 수 있는 GitHub Secrets:

```text
DEPLOY_HOST
DEPLOY_SSH_KEY
FRONTEND_PROD_ENV
```

`FRONTEND_PROD_ENV`는 Vite 운영 환경변수가 필요할 때만 사용한다.

## 10. 아직 남은 서버 작업

프론트 자동배포와 별개로 서버에는 Nginx 설정과 HTTPS 인증서가 필요하다.

남은 작업:

```text
Nginx server block 작성
도메인 DNS 연결
Let's Encrypt 인증서 발급
/api, /oauth2, /login reverse proxy 설정
React dist 정적 파일 경로 설정
```
