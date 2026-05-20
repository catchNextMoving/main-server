# Nginx OAuth Forward Headers 설정

Google OAuth 로그인에서 아래 오류가 나면 이 문서를 따른다.

```text
400 오류: redirect_uri_mismatch
```

특히 Google 에러 URL 안의 `redirect_uri`가 아래처럼 `http`로 만들어지면 Nginx reverse proxy 헤더 설정이 부족한 것이다.

```text
http://www.catchnexttrading.com/login/oauth2/code/google
```

정상 목표는 아래처럼 `https`여야 한다.

```text
https://www.catchnexttrading.com/login/oauth2/code/google
```

## 1. Nginx 설정 파일 위치 확인

서버에서 실행:

```bash
sudo nginx -T | grep -n "server_name\|proxy_pass\|catchnexttrading"
```

현재 서버에서는 다음 파일이 사용 중이다.

```text
/etc/nginx/sites-enabled/catchnexttrading.com
```

보통 `sites-enabled` 파일은 실제 파일이 아니라 symlink다.

확인:

```bash
ls -l /etc/nginx/sites-enabled/catchnexttrading.com
```

대부분 원본은 아래 파일이다.

```text
/etc/nginx/sites-available/catchnexttrading.com
```

원본 파일을 수정한다.

```bash
sudo nano /etc/nginx/sites-available/catchnexttrading.com
```

만약 symlink가 아니면 enabled 파일을 직접 수정한다.

```bash
sudo nano /etc/nginx/sites-enabled/catchnexttrading.com
```

## 2. proxy location에 헤더 추가

아래 경로들은 Spring Boot로 reverse proxy 되어야 한다.

```text
/api/
/oauth2/
/login/
```

각 location 안에 아래 헤더를 추가한다.

```nginx
proxy_set_header Host $host;
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Forwarded-Host $host;
```

예시:

```nginx
location /api/ {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-Host $host;
}

location /oauth2/ {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-Host $host;
}

location /login/ {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-Host $host;
}
```

핵심은 아래 줄이다.

```nginx
proxy_set_header X-Forwarded-Proto $scheme;
```

이 값이 있어야 Spring Boot가 외부 요청이 HTTPS였다는 것을 알 수 있다.

## 3. root 도메인 redirect도 HTTPS로 수정

현재 설정에 아래처럼 되어 있으면:

```nginx
return 301 http://www.catchnexttrading.com$request_uri;
```

아래처럼 바꾼다.

```nginx
return 301 https://www.catchnexttrading.com$request_uri;
```

## 4. 저장 후 Nginx 반영

nano 저장:

```text
Ctrl + O
Enter
Ctrl + X
```

문법 확인:

```bash
sudo nginx -t
```

정상이라면:

```bash
sudo systemctl reload nginx
```

## 5. Spring Boot prod 설정도 필요

백엔드 prod 설정에 아래 값이 있어야 한다.

```properties
server.forward-headers-strategy=framework
```

파일:

```text
weasel-api/src/main/resources/application-prod.properties
```

이 설정이 있어야 Spring Boot가 Nginx의 `X-Forwarded-*` 헤더를 사용해서 OAuth redirect URI를 만든다.

## 6. 정상 여부 확인

브라우저에서 다시 로그인 시작:

```text
https://www.catchnexttrading.com/oauth2/authorization/google
```

Google 에러가 다시 난다면 URL 안의 `redirect_uri` 값을 확인한다.

정상 목표:

```text
https://www.catchnexttrading.com/login/oauth2/code/google
```

아직 실패 상태:

```text
http://www.catchnexttrading.com/login/oauth2/code/google
```

아직 `http`라면 다음 중 하나가 반영되지 않은 것이다.

```text
Nginx X-Forwarded-Proto 헤더
Spring Boot server.forward-headers-strategy=framework
Nginx reload
백엔드 재배포
```
