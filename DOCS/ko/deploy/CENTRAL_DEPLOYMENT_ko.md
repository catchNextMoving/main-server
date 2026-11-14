# 중앙 자동배포 연동

`release: vMAJOR.MINOR.PATCH` 또는 `release: vMAJOR.MINOR.PATCH-beta.N` 제목의 main 릴리스 PR을
사용자가 머지하면 `.github/workflows/publish-and-deploy.yml`이 다음 순서로 실행된다. 전체 릴리스
과정과 사용자 승인 단계는 `RELEASE_PROCESS_ko.md`를 따른다.

1. PR merge 여부, PR 테스트 성공 상태, 제목의 릴리스 버전과 merge commit의 `main` ancestry를 검증한다.
2. merge commit에 해당 버전의 annotated tag를 생성한다.
3. 태그 버전을 적용해 `weasel-api`와 `weasel-batch` 실행 JAR을 빌드한다.
4. `linux/amd64` 운영 이미지를 릴리스 버전 태그와 source SHA 태그로 GHCR에 게시한다.
5. 두 이미지의 정확한 `sha256` digest를 확보한다.
6. 중앙 배포 인증이 설정된 경우 각 서비스에 대해 `catchNextMoving/deployment`의 `deploy-service.yml`을 호출한다.

`.github/workflows/develop-pull-request-test.yml`은 `develop` 대상 PR에서 소형 테스트를 실행하고,
`.github/workflows/pull-request-test.yml`은 `main` 대상 PR에서 소형·중형 테스트를 실행한다. main PR
머지 후 배포 Workflow에서는 동일한 테스트를 반복하지 않고 소형·중형이 모두 성공해야 기록되는
`ci/pull-request-test/main` 상태를 확인한다.

## Kotlin 실행 계약

빌드와 테스트는 JDK 25를 사용하고, Docker 이미지는 `eclipse-temurin:25-jre-jammy`에서 실행한다.
Kotlin 표준 라이브러리와 reflection·Jackson Kotlin 모듈은 실행 JAR에 포함되므로 호스트에 Kotlin이나
JDK를 별도로 설치하지 않는다. Gradle Kotlin DSL에서도 `releaseVersion` 속성과
`weasel-api.jar`, `weasel-batch.jar` 파일명을 유지하며 이미지의 진입점은 `java -jar /app/application.jar`다.
언어 전환으로 중앙 서비스 식별자, Compose 포트·볼륨, 배치 CLI 또는 운영 환경변수를 바꾸지 않는다.

## 이미지와 중앙 서비스 식별자

| 중앙 서비스 | GHCR 이미지 |
|---|---|
| `weasel-api` | `ghcr.io/catchnextmoving/weasel-api` |
| `weasel-batch` | `ghcr.io/catchnextmoving/weasel-batch` |

중앙 Workflow에는 태그가 아니라 `ghcr.io/...@sha256:<digest>` 형식의 불변 이미지 주소를 전달한다.
`source_repository`와 `source_sha`에는 각각 GitHub Actions의 현재 저장소와 릴리스 태그가 가리키는
`main` 커밋 SHA를 전달한다.

## 중앙 호출 활성화

다음 GitHub Actions 설정이 모두 존재할 때만 중앙 배포 호출이 활성화된다.

- GitHub App Client ID를 담은 Repository Variable `CNT_DEPLOY_CLIENT_ID`
- Repository Secret `CNT_DEPLOY_APP_PRIVATE_KEY`

둘 중 하나라도 없으면 이미지 게시는 정상적으로 수행하고 중앙 배포 호출만 건너뛴다. 중앙 Workflow
또는 App 구성이 준비되지 않은 동안에는 위 Variable과 Secret을 등록하지 않는다.

GitHub App `catchnext-deployment-dispatcher`는 `catchNextMoving/deployment` 저장소에 설치하고 Repository permission `Actions: write`를 부여한다. 호출 대상은 다음과 같다.

```text
POST /repos/catchNextMoving/deployment/actions/workflows/deploy-service.yml/dispatches
ref: main
```

## 역할 경계

이 저장소는 테스트, 애플리케이션 이미지 생성, GHCR 게시 및 중앙 Workflow 호출까지만 담당한다. 운영 Docker Compose, PostgreSQL migration 실행 순서, Nginx 전환, health 판정, Blue/Green 및 롤백은 중앙 `deployment` 저장소가 담당한다.

- `weasel-api`: Blue/Green 배포 대상
- `weasel-batch`: 단일 인스턴스 교체 대상이며 Blue와 Green에서 동시에 실행하지 않는다.

## 운영 환경 주입

운영 주소와 Secret은 이미지에 포함하지 않는다. 중앙 Compose가 서버의 비추적 환경파일 또는 Secret 저장소에서
값을 읽어 컨테이너에 주입한다.

- API와 Batch는 동일한 PostgreSQL에 `DB_PROD_URL`, `DB_PROD_USERNAME`, `DB_PROD_PASSWORD`로 연결한다.
- API와 Batch는 session-event Redis에 `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `REDIS_DATABASE`로 연결한다. Batch의 공개 ZIP 다운로드는 Binance REST 가중치 대상이 아니지만, 종목 정보 `exchangeInfo` 호출은 공용 제한기를 사용하므로 Batch 컨테이너에도 Redis 접속 설정이 필요하다.
- 검색 idempotency Redis는 Python 검색엔진 소유이며 해당 서비스에 별도 접속정보를 주입한다.
- Blue와 Green API는 동일한 PostgreSQL, session-event Redis와 첨부파일 영속 볼륨을 공유한다.
- 계정당 SSE 연결 한도는 `CHART_SEARCH_STREAM_MAX_CONNECTIONS_PER_USER`(기본 4), 점유 lease는 `CHART_SEARCH_STREAM_CONNECTION_LEASE_MILLIS`(기본 60000ms)로 지정한다. 기존 session-event Redis의 `CHART_SEARCH_STREAM_CONNECTION_NAMESPACE`(기본 `weasel:chart-search:connections`)를 Blue/Green이 동일하게 사용한다. heartbeat 주기보다 긴 lease를 설정하고 Nginx는 `Last-Event-ID`를 보존한다. 상세 동작은 [API 다중 인스턴스 런타임](API_MULTI_INSTANCE_RUNTIME_ko.md#sse-연결-수와-재연결-소유권)을 따른다.
- USER 검색 한도는 `CHART_SEARCH_USER_MAX_REQUESTS`(기본 20), `CHART_SEARCH_RATE_LIMIT_WINDOW_SECONDS`(기본 3600)로 주입한다. 두 값은 양수이며 Blue/Green에 동일하게 적용한다. 생략하면 기본값으로 제한하고 공용 DB의 검색 이력으로 사용량을 판정한다. Nginx의 IP별 요청 속도 제한과는 별개다.

비회원 랜딩 검색은 [비회원 검색 API의 운영 설정](../search/guest-chart-search_ko.md#운영-설정)을 따른다. Blue/Green에 동일한 `GUEST_SEARCH_*` 제한을 적용하고 실제 연결 프록시를 `GUEST_SEARCH_TRUSTED_PROXIES`에 지정한다. `/api/v1/public/chart-search`의 프록시 응답 대기는 검색 예산보다 길게 설정한다(기본 예산 120초에서는 150초 이상).

### 매매일지 Binance 제한기 배포

- 중앙 API·Batch Compose는 서버의 `/etc/catchnexttrading/weasel.env`를 함께 읽는다. 매매일지 연결/동기화를 사용하려면 이 비추적 환경파일 또는 이를 관리하는 Secret 저장소에 `TRADING_JOURNAL_ENCRYPTION_KEY`를 설정한다. 값은 임의의 32-byte 키를 Base64로 인코딩한 문자열이며, 이미지·Git에 원문을 포함하지 않는다. Blue/Green은 동일한 값을 사용하고, 이미 암호화한 자격 증명을 계속 읽을 수 있도록 배포마다 재생성하거나 삭제하지 않는다.
- 제한기가 없는 구버전 프로세스의 요청은 새 코드로 제어할 수 없다. 같은 IP의 API·Batch 호출 모두 공용 제한기를 사용해야 한다.
- 현재 중앙 Blue/Green 배포에는 별도의 일반 migration 실행 단계가 없다. 새 API가 시작되면 활성화된 Spring Flyway가 미적용 migration을 V51까지 적용하고, 중앙 배포는 readiness 성공 후 트래픽을 전환한다. V51 첫 적용에서 기존 매매일지 작업이 남아 있다면 아래 구 worker 종료 순서를 따른다. 적용 성공과 readiness를 확인하며, 기존 체결/원장 데이터를 초기화하거나 아카이브를 다시 생성할 필요는 없다. 기존 V34→V38 bigint 유지보수 절차는 이번 매매일지 migration을 위한 절차가 아니다.
- 같은 공인 outbound IP의 API Blue/Green과 Batch는 동일한 Redis 논리 DB와 `BINANCE_RATE_LIMIT_EGRESS_GROUP`을 사용한다. 이 값은 비밀키나 실제 IP 주소가 아니라 운영자가 정하는 그룹 이름이다. 한 IP이고 모두 기본값 `default`를 사용하면 별도 환경변수 추가는 필수가 아니다.
- 가중치 예산과 lease도 모든 인스턴스에 동일하게 적용한다. 기본값은 `BINANCE_FUTURES_WEIGHT_BUDGET=2160`, `BINANCE_SPOT_WEIGHT_BUDGET=5400`, `BINANCE_REQUEST_WEIGHT_LEASE=60s`이며, 변경하지 않으면 생략할 수 있다. DB 작업 선점 검사는 `TRADING_JOURNAL_WORKER_POLL_INTERVAL=1000`이 기본이다.
- 기존 session-event Redis의 AOF·영속 볼륨·`noeviction` 정책을 유지한다. 배포 중 `weasel:binance:{그룹}:...` 키나 Redis 볼륨을 초기화하지 않는다. Batch에서도 실제 Redis 접속이 되는지 확인한다. Redis 장애 시 요청은 우회 실행하지 않고 대기한다.
- 프론트는 `WAITING_RATE_LIMIT`를 실패로 처리하지 않고 같은 `syncId`의 폴링을 유지한다. `retryAt`은 다음 시도 시각이며, 서버가 자동 재개한다. 배포 후 경로·상태·관측 가중치 로그와 대기/재개를 확인한다. 명세 비용과 예산 및 복구 한계는 [공용 요청 가중치 제한](../trading-journal/request-weight_ko.md)을 따른다.

매매일지 작업 인계는 [요청 가중치·실행 복구 계약](../trading-journal/request-weight_ko.md)을 따른다. V51 첫 적용에서 기존 작업이 남아 있다면 구 API 동기화 접수를 차단하고 모든 구 worker를 종료한 뒤 마이그레이션/새 API 기동을 수행한다. 이 경우 Green 기동의 자동 Flyway가 구 worker 종료보다 먼저 실행되면 안 된다. 사용자·기존 작업이 없고 구·신 버전이 함께 살아 있는 동안 동기화 요청도 발생하지 않는 환경에서는 기존 Blue/Green 절차를 그대로 사용할 수 있다. 테스트용 작업도 확인한다. 첫 전환 이후 같은 작업 계약에서는 Blue/Green이 공용 DB에서 작업을 선점하고 같은 IP의 Redis 예산을 공유한다. 중앙 배포는 구 인스턴스에 정상 종료 신호를 전달해야 하며, 프록시 전환 자체는 선점 중단 신호가 아니다.

`TRADING_JOURNAL_EXECUTION_LEASE=120s`는 HTTP timeout + 5초보다 길게 설정한다. 실행기 종료 대기는 `TRADING_JOURNAL_SHUTDOWN_AWAIT_SECONDS=25`이며 실제 프로세스 종료 유예는 HTTP 응답·DB 저장 시간을 포함해 충분히 확보해야 한다. 강제 종료는 lease 만료 후 복구되므로 전체 큐를 비울 때까지 기다리지 않는다.

## Batch 실행 계약

운영 API 컨테이너는 호스트 systemd, sudo 또는 Docker socket에 접근하지 않는다. 어드민 수동 실행은 API가
bind mount된 `/run/catchnexttrading/manual-batch.sock`에 숫자 request id 한 줄을 보내면 호스트의 systemd
socket activation 실행기가 해당 요청의 `weasel-batch` one-shot 컨테이너를 기동한다. 실행기는 성공적으로
기동 요청을 수락한 경우에만 `STARTED` 한 줄을 응답한다. 수동 요청을 찾기 위한 timer나 주기적인 DB 조회는
두지 않는다.

운영 API에는 `ADMIN_BATCH_MANUAL_LAUNCHER_MODE=unix-socket`과 socket 경로를 주입한다. socket은 API 컨테이너
사용자에게 연결 권한만 허용하고, 호스트 실행기는 숫자 request id 외의 입력을 거부한다. 시장·심볼·날짜는
배치가 공용 DB의 요청 snapshot에서 읽으며, 같은 Job을 동시에 두 컨테이너에서 실행하지 않는다. 자동 Batch는
확정된 별도 systemd timer에서 동일한 `weasel-batch` 이미지를 one-shot으로 실행한다.

## Nginx 프록시 계약

중앙 Nginx는 `/api/`, `/oauth2/`, `/login/` 요청을 현재 활성 API로 전달하고 다음 헤더를 보존한다.

```nginx
proxy_set_header Host $host;
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Forwarded-Host $host;
```

특히 `X-Forwarded-Proto`가 누락되면 Google OAuth callback이 `http`로 생성될 수 있다. API 운영 설정의
`server.forward-headers-strategy=framework`와 함께 적용한다.

API의 JSON gzip 압축은 내장 Tomcat이 처리한다. 중앙 프록시는 요청 `Accept-Encoding`과 응답
`Content-Encoding`, `Vary`를 보존하고, 이미 gzip인 본문을 중복 압축하거나 인코딩 헤더만 제거하지 않는다.
`proxy_set_header Accept-Encoding ""`처럼 upstream 협상을 막는 설정을 두지 않는다.
SSE는 `text/event-stream`으로 API 압축 대상에서 제외하며 `Cache-Control: no-cache, no-transform`과
`X-Accel-Buffering: no`를 유지한다. 상세 전송 계약과 로컬 검증 범위는
[마켓 데이터 API](../market/front/market-data-api_ko.md#http-응답-압축)를 따른다.
이 저장소의 로컬 검증은 중앙 Nginx 경유 동작을 입증하지 않으므로 실제 프록시 전달은 배포 시 별도 확인한다.

## 모니터링 연결

애플리케이션 메트릭 인증·JSON 로그와 공용 대시보드/알림 원본의 환경 주입 계약은
[운영 모니터링 연동 계약](PRODUCTION_MONITORING_ko.md)을 따른다. 중앙 배포는 원본의 서버 저장소 SHA를 고정해
가져오며 운영 수집 대상·비밀 값·보관 정책·알림 전달과 블루/그린 대상 갱신을 담당한다.
