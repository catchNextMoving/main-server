 # 백엔드 자동배포 TODO

이 문서는 GitHub Actions로 Spring Boot 백엔드를 자동 배포하기 위해 해야 할 일을 순서대로 정리한 체크리스트다.

현재 목표는 다음 구조다.

```text
서버 1대
  - Nginx
  - Spring Boot 백엔드
  - 추후 React 정적 파일 배포
```

DB는 일단 서버 내부에 두지 않고 외부 PostgreSQL을 사용한다고 가정한다.

## 1. 서버 준비

최소 사양:

```text
Ubuntu 22.04 또는 24.04
1 vCPU
RAM 1GB
디스크 20GB 이상
Swap 1GB 이상
```

가능하면 권장:

```text
2 vCPU
RAM 2GB
디스크 40GB 이상
```

## 2. 서버 패키지 설치

서버에 접속해서 실행한다.

```bash
sudo apt update
sudo apt install -y openjdk-21-jre nginx
```

## 3. 백엔드 실행용 유저 생성

Spring Boot 앱은 `weasel` 유저로 실행한다.

서버에서 실행:

```bash
sudo useradd --system --home /opt/weasel --shell /usr/sbin/nologin weasel
sudo mkdir -p /opt/weasel
sudo chown -R weasel:weasel /opt/weasel
```

## 4. 배포용 SSH 키 생성

로컬 PC에서 실행한다.

```bash
ssh-keygen -t ed25519 -C "github-actions-weasel-deploy" -f ./weasel-deploy-key
```

아래 두 파일이 생성된다.

```text
weasel-deploy-key
weasel-deploy-key.pub
```

주의:

```text
이 두 파일은 절대 git에 커밋하지 않는다.
```

weasel-deploy-key
- private key
- GitHub Secret DEPLOY_SSH_KEY에 넣을 값
- 절대 공개하면 안 됨
- git commit 금지

weasel-deploy-key.pub
- public key
- 서버의 /home/deploy/.ssh/authorized_keys에 넣을 값
- 공개되어도 비교적 안전


## 5. 서버에 deploy 유저 생성

GitHub Actions는 `deploy` 유저로 서버에 접속한다.

서버에서 실행:

```bash
sudo adduser deploy
sudo mkdir -p /home/deploy/.ssh
sudo nano /home/deploy/.ssh/authorized_keys
```

`authorized_keys`에 로컬에서 만든 공개키 내용을 붙여넣는다.

```text
weasel-deploy-key.pub
```

권한 설정:

```bash
sudo chown -R deploy:deploy /home/deploy/.ssh
sudo chmod 700 /home/deploy/.ssh
sudo chmod 600 /home/deploy/.ssh/authorized_keys
```

## 6. deploy 유저에 제한 sudo 권한 부여

GitHub Actions가 jar와 env 파일을 교체하고 systemd 서비스를 재시작할 수 있어야 한다.

서버에서 실행:

```bash
sudo visudo
```

아래 내용을 추가한다.

```text
deploy ALL=(root) NOPASSWD: /usr/bin/mkdir -p /opt/weasel, /usr/bin/install -o weasel -g weasel -m 644 /tmp/weasel-api-*.jar /opt/weasel/weasel-api.jar, /usr/bin/systemctl restart weasel-api, /usr/bin/systemctl --no-pager --full status weasel-api
deploy ALL=(root) NOPASSWD: /usr/bin/install -o weasel -g weasel -m 600 /tmp/weasel-env-* /opt/weasel/.env
```

## 7. systemd 서비스 등록

서버에서 실행:

```bash
sudo nano /etc/systemd/system/weasel-api.service
```

아래 파일의 내용을 붙여넣는다.

```text
deploy/weasel-api.service.example
```

그 다음 실행:

```bash
sudo systemctl daemon-reload
sudo systemctl enable weasel-api
```

아직 직접 시작하지 않아도 된다.

첫 GitHub Actions 배포가 성공하면:

```text
/opt/weasel/weasel-api.jar
/opt/weasel/.env
```

두 파일이 자동으로 서버에 올라가고 `weasel-api` 서비스가 재시작된다.

## 8. GitHub Secrets 생성

GitHub 저장소에서 이동:

```text
Settings
Secrets and variables
Actions
New repository secret
```

필수 Secret:

```text
DEPLOY_HOST : www.catchnexttrading.com
DEPLOY_USER : deploy
DEPLOY_SSH_KEY : b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
QyNTUxOQAAACDWLjTX5h8jB8zIY8XOMxYYW7HjKfNVZnF2lPWqdYvzRQAAAKCNY6gZjWOo
GQAAAAtzc2gtZWQyNTUxOQAAACDWLjTX5h8jB8zIY8XOMxYYW7HjKfNVZnF2lPWqdYvzRQ
AAAEBHvF+vYC9uGEJ7klVdY7yjccStXgrDHu9npyNMDybW49YuNNfmHyMHzMhjxc4zFhhb
seMp81VmcXaU9ap1i/NFAAAAHGdpdGh1Yi1hY3Rpb25zLXdlYXNlbC1kZXBsb3kB

WEASEL_PROD_ENV
```

값 예시:

```text
DEPLOY_HOST=서버 IP 또는 도메인
DEPLOY_USER=deploy
DEPLOY_SSH_KEY=weasel-deploy-key 파일 내용 전체
```

`WEASEL_PROD_ENV`에는 운영 백엔드 환경변수를 통째로 넣는다.

예시:

```properties
FRONTEND_BASE_URL=https://www.catchnexttrading.com

DB_URL=jdbc:postgresql://db-host:5432/weasel
DB_USERNAME=...
DB_PASSWORD=...

GOOGLE_CLIENT_ID=...
GOOGLE_CLIENT_SECRET=...

PORTONE_API_SECRET=...
PORTONE_STORE_ID=...
PORTONE_IDENTITY_CHANNEL_KEY=...
PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY=...
PORTONE_KG_INICIS_BILLING_CHANNEL_KEY=...
PORTONE_WEBHOOK_SECRET=...

IDENTITY_HASH_SECRET=...
```

선택 Secret:

```text
DEPLOY_PORT=22
DEPLOY_PATH=/opt/weasel
DEPLOY_SERVICE_NAME=weasel-api
```

기본값을 그대로 쓸 거면 선택 Secret은 만들지 않아도 된다.

## 9. 첫 배포 실행

둘 중 하나로 실행한다.

```text
main 브랜치에 push 또는 merge
```

또는 GitHub에서 수동 실행:

```text
Actions
Deploy backend
Run workflow
```

배포 workflow가 하는 일:

```text
weasel-api bootJar 빌드
/opt/weasel/weasel-api.jar 업로드
WEASEL_PROD_ENV 내용으로 /opt/weasel/.env 생성
weasel-api systemd 서비스 재시작
systemd 상태 출력
```

## 10. 서버 상태 확인

배포 후 서버에서 확인:

```bash
sudo systemctl status weasel-api
sudo journalctl -u weasel-api -n 200 --no-pager
```

systemd 서비스 파일을 수정한 뒤라면 먼저 설정을 다시 읽고 재시작한다.

```bash
sudo systemctl daemon-reload
sudo systemctl restart weasel-api
```

서비스 상태만 깔끔하게 확인하려면:

```bash
sudo systemctl status weasel-api --no-pager
```

정상 배포라면 아래 상태가 보여야 한다.

```text
Active: active (running)
```

실패한 배포라면 아래처럼 보인다.

```text
Active: failed
```

실패하면 우선 확인할 것:

```text
Java 21 설치 여부
DB_URL에 서버가 접근 가능한지
DB_USERNAME / DB_PASSWORD가 맞는지
GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET 값이 있는지
PortOne 값이 필요한 시점에 비어 있지 않은지
IDENTITY_HASH_SECRET 값이 있는지
```

## 11. 아직 남은 작업

이 문서는 백엔드 jar 자동배포까지만 다룬다.

아직 해야 할 작업:

```text
Nginx 설정
HTTPS 인증서 설정
React 프론트 빌드 배포
/api, /oauth2, /login 요청을 localhost:8080으로 reverse proxy
Google OAuth 운영 redirect URI 등록
PortOne webhook 운영 URL 등록
```

PortOne 웹훅 URL은 나중에 다음 형태가 된다.

```text
https://www.catchnexttrading.com/api/v1/payments/portone/webhook
```
