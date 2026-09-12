# 검색 부하 테스트 실행 절차

## 실험 계약

- 발생기: 개발 PC. 대상: `https://catchnexttrading.com`, k6 hosts 설정으로 `172.30.1.200`에 직접 연결한다. TLS 검증은 유지한다.
- Google 계정을 추가로 만들지 않는다. 내부 fixture CLI가 `loadtest:<runId>:<번호>` 계정과 Spring Session 세션을 생성한다.
- 계정 역할은 ADMIN, 검색 등급은 FREE다. 역할은 검색 등급과 별개다. 각 VU가 서로 다른 계정을 사용하며 한 검색이 끝나야 다음 검색을 시작한다.
- 짧은 단일 검색 점검 후 본 실험은 4명부터 시작한다. 이후 8, 16, 24, 32명으로 올리되 각 단계의 지연·실패·큐 추이를 보고 계속할지 결정한다.
- 다음 단계는 고정 유입률 실험이다. 사용자 수와 초당 유입량은 서로 다른 실험 변수다. 실제 완료 처리량과 `dropped_iterations`를 함께 기록한다.
- 스레드 수와 큐 크기는 한 번에 하나씩 바꾼다. 이미지·검색 옵션·계정 등급·캐시 조건·배포 이미지·발생기 버전을 기록한다.

## 도구 범위와 현재 증거

`weasel-api:loadFixtureBootJar`는 `weasel-api/build/libs/weasel-load-fixture.jar`를 만든다.
`src/loadTest`는 일반 API JAR에 포함되지 않으며 공개 로그인 우회 API도 추가하지 않는다.
발급 CLI는 서버에서 기존 DB/세션 환경변수를 사용한다. 비밀 값을 출력하거나 채팅에 붙이지 않는다.

2026-09-12 검증 범위:

- 독립 Docker DB/Redis: 계정 4개 생성, 파일 모드 0600, 중복 발급 거부, 활동 FK가 있는 계정 삭제 거부와 전체 트랜잭션 롤백, 미사용 계정 삭제 통과.
- 실제 운영 DB/Redis: `preflight-20260912-a` 계정 4개를 생성하고 개발 PC k6 2.2.0으로 서로 다른 userId/sub, ADMIN/FREE 인증 확인. 16/16 검사 통과.
- 해당 계정/지갑 삭제와 세션 폐기 후 같은 쿠키로 재인증 불가 확인. 4/4 검사 통과. 비밀 manifest 복사본은 삭제했다.
- 검색은 실행하지 않았다. 이 결과는 검색 처리량, SSE 부하, 검색 데이터 정리 또는 신규 실행기 운영 배포의 증거가 아니다.

## 계정 발급과 인증 사전 점검

CLI 형식:

```text
java -jar weasel-load-fixture.jar provision RUN_ID COUNT /private/path/accounts.json
java -jar weasel-load-fixture.jar revoke RUN_ID COUNT /private/path/accounts.json
java -jar weasel-load-fixture.jar purge-empty RUN_ID COUNT /private/path/accounts.json
```

- `LOAD_TEST_FIXTURE_ACK=YES`를 명시해야 한다. COUNT는 1~64다.
- RUN_ID는 8~40자의 영문 소문자/숫자/하이픈이다. 실행마다 새 값을 사용한다.
- Linux의 접근 제한 폴더에서 실행한다. manifest는 생성 전 0600으로 만들고 기존 파일을 덮어쓰지 않는다.
- 세션 비활동 만료는 30분이다. 실험 직전에 새로 발급하고 끝나면 명시적으로 폐기한다.
- `.invalid` 이메일과 synthetic subject를 사용하며 실제 Google OAuth 서버는 호출하지 않는다. 따라서 로그인 제공자의 성능 시험이 아니다.
- Windows로 복사할 때 먼저 폴더 ACL을 현재 사용자/SYSTEM만 허용하도록 제한한다. Git 무시 대상 `build/loadtest-private`를 사용한다. `k6 archive`, 클라우드 업로드 또는 HTTP 디버그 로그에 manifest가 포함되지 않도록 한다.
- `tools/loadtest/auth-smoke.js`는 정확히 4개 계정의 인증만 확인한다. `LOAD_TEST_MANIFEST`는 값이 아니라 파일 경로다. `EXPECT_REVOKED=yes`는 세션 폐기 후 인증 불가를 확인한다.

## Nginx IP 제한의 한시적 제외

`tools/loadtest/nginx-exemption.py`는 서버 운영자가 sudo로 실행하는 임시 도구다.
명령이 실패하고 원본 복구 검사가 성공한 경우 예외 적용 성공이 아니다. 마지막 `Enabled` 메시지와 개발 PC 응답 헤더를 확인한다.
SSH에서 확인된 발생기 주소는 `172.30.1.9`이며, HTTP에서 실제 적용됐는지는 아래 응답 헤더로 확인해야 한다.

```bash
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py on --ip 172.30.1.9
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py status
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py off
# 선택 사항: 120분 후 자동 해제
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py on --ip 172.30.1.9 --minutes 120
```

적용은 실제 부하 실행 직전에 한다. **시간을 생략하면 자동 만료 없이 `off` 또는 서버 재부팅까지 유지한다.**
자동 만료가 필요할 때만 양수 `--minutes`를 지정한다. 기존 60분 상한은 없고, 지정된 경우에만
root 소유 복구 스크립트를 systemd timer로 실행한다. `on`은 예외 켜기(대상 IP 제한 제외), `off`는 예외 끄기(정상 제한 복원)다.
기존 `enable`/`disable`은 별칭이며 `enable`도 시간을 생략하면 수동 해제 방식이다.
동일 IP/시간 설정으로 `on`을 반복하면 변경하지 않고, 기존 만료 시각도 연장하지 않는다.
IP나 만료 방식을 바꿀 때는 먼저 `off`를 실행한다. 이미 정상 상태에서 `off`를 반복해도 안전하다.
이전 타이머와 복구 서비스는 새 예외를 만들기 전에 중지하며, 중지 실패 시 적용하지 않는다.
`status`는 디스크 설정 상태만 표시하므로 실제 적용은 응답 헤더로 확인한다. 종료 시 `off`는 운영자가 반드시 수행한다.
일반 API 제한만 정확한 `/32`에 대해 제외하고 OAuth 제한은 그대로 둔다. 나머지 IP는 기존 10 req/s, burst 20 제한을 유지한다.
기존 shared-memory zone의 key를 바꾸지 않고 임시 zone을 사용한다. 설정 검사 실패 시 원본을 복원한다.
IP 허용 규칙 자체는 `/run`에만 저장하므로 서버 재부팅 시 사라져 일반 IP 제한으로 돌아간다.
Nginx 1.28의 `geo`/`map` 내부 include는 wildcard를 처리하지 않으므로 사용하지 않는다.
`server`의 기본 플래그를 0으로 설정하고 일반 include로 임시 규칙을 읽는다. 규칙은 정확한
`$remote_addr`가 일치할 때 플래그만 1로 바꾸며 URL 변경이나 proxy 동작은 하지 않는다.
임시 디렉터리 전체가 없어도 설정 검사와 시작이 가능해야 한다. 검사 이미지는 운영과 같은
Nginx 1.28.3의 digest로 고정하며, `stable-alpine` 같은 가변 태그를 사용하지 않는다.
재부팅으로 허용 규칙이 사라졌다면 `off`로 남은 설정/상태를 정리한 후 다시 `on`한다.
동시 적용/복구는 파일 잠금으로 차단하며, 복구 중 reload가 실패해도 같은 명령으로 재시도할 수 있다.

개발 PC에서 도메인/TLS를 유지한 내부주소 연결의 응답 헤더 `X-Catchnext-Loadtest-Exempt: 1`을 확인한다.
0이면 중단하고 NAT 경로를 확인한다. X-Forwarded-For 위조로 예외를 만들지 않는다.
예외가 활성화된 동안 Nginx 수정·배포를 하지 않는다. 중간에 다른 변경이 생기면 복구 도구는
IP 허용 파일을 제거하고 현재 설정의 검사/reload를 시도하되, 원본으로 덮어쓰지 않고 운영자 조정을 요청한다.
설정 검사/reload 자체가 실패하면 실행 중인 Nginx에는 이전 설정이 남을 수 있으므로 로그와 응답 헤더를 확인해야 한다.

## 검색 발생기: SSE 주 경로, 종료 후 상태 API 보조 확인

`search-load.js`는 주기적인 메시지/상태 조회를 하지 않는다. 프런트의 스레드별 SSE 구독과
`snapshot`/`chart-search` 이벤트를 사용한다. 준비 snapshot 수신 → 이미지 검색 제출 → 해당
`userMessageId`/`requestId`의 완료 이벤트 수신 순서이며, 이전 검색이나 중복 이벤트는 현재 검색으로 세지 않는다.
기본 요청은 IMAGE_ONLY다. 실행 식별용 문구를 검색 prompt로 보내지 않고 스레드 제목과 로그에만 남긴다.
SUCCEEDED와 결과 payload 구조를 검사하지만 0건 결과도 허용한다. 이는 검색 품질/정답률 검증이 아니다.

- `smoke`: 기본 4명, 각 1회 검색. 총 요청 상한 기본 4회.
- `closed`: 사용자마다 SSE 연결 하나를 유지하고 완료 후 1초 think time을 거쳐 다음 검색을 제출한다.
  k6 iteration은 검색 한 건이 아니라 사용자 세션 전체다. 처리량은 검색 완료 이벤트 시각으로 계산한다.
- `arrival`: 별도 보조 유입률 실험. iteration마다 SSE 연결과 검색 1회를 수행한다.
  이 모드는 연결 수립 비용을 포함하며 지속 연결 closed 실험과 동일한 부하라고 주장하지 않는다.
  고정된 서로 다른 계정 수 안에서만 VU를 사용하고 `dropped_iterations`를 기록한다.

재연결 시 마지막 이벤트 ID를 전송하고 기본 3초 뒤 재접속한다. `server-restarting`의 대기 시간을
반영하며, 검색 전체 제한 시간은 재연결해도 연장하지 않는다. snapshot을 통해 완료를 복구할 수 있지만
disconnect/reconnect/snapshot completion을 별도 계수한다. 이는 프런트의 검색 상태 수신 경로를
재현하는 프로토콜 시험이지 브라우저 렌더링·전체 UI·모든 네트워크 장애 동작의 동등성 시험은 아니다.

각 VU의 SSE 세션 종료 후 확인 가능한 각 requestId에 대해 상태 API를 **한 번씩만** 조회한다.
상태 API가 SUCCEEDED여도 SSE 완료가 없으면 실패다. 서버 상태와 이벤트의 요청/메시지 ID,
완료 시각, 상태, 결과 개수도 대조한다. requestId조차 받지 못한 요청은 실패로 기록하고 자동 재제출하지 않는다.
강제 중단 시 다른 VU의 보조 조회가 생략될 수 있으므로 실행 로그와 fixture 데이터의 사후 점검이 필요하다.

### 고정 발생기 빌드와 실행

표준 k6만으로 실행하지 않는다. `build-sse-k6.py`가 k6 2.2.0과 고정 revision의 xk6-sse를 빌드한다.
전송 패치는 SSE 요청의 redirect/proxy 경유를 막고, HTTP 상태/content-type을 검사하며,
지속 연결에서도 검색별 제한 시간을 갱신할 수 있게 한다. 연결 handshake에도 남은 제한 시간을
적용하므로 재접속이 멈춰도 완료 제한이 무한히 늘어나지 않는다. 소스 체크섬과 빌더 이미지 digest를 검사한다.
빌드 컨테이너에는 `build/loadtest-tools`만 마운트하며 비밀 manifest 디렉터리를 마운트하지 않는다.

```powershell
python tools/loadtest/build-sse-k6.py --os windows
$env:LOAD_TEST_ACK='YES'
$env:LOAD_TEST_MANIFEST='C:/private/path/accounts.json'
$env:LOAD_TEST_IMAGE='C:/private/path/approved-chart.png'
$env:LOAD_TEST_USERS='4'
$env:LOAD_TEST_MODE='smoke'
$env:LOAD_TEST_MAX_SEARCHES='4'
./build/loadtest-tools/k6-sse.exe run tools/loadtest/search-load.js
```

운영 요청 전에 이미지와 요청 수 상한을 승인된 실험 조건으로 확정한다. `LOAD_TEST_MOCK=yes`는
고정된 loopback 모의 서버에만 연결하는 테스트 설정이며 운영 실행에는 설정하지 않는다.
일반 HTTP 요청도 직접 LAN 경로로 보내도록 발생기 프로세스의 HTTP_PROXY/HTTPS_PROXY/ALL_PROXY를 제거한다.
운영 모드에서는 Nginx 예외 응답 헤더가 확인되지 않으면 검색을 제출하지 않는다.

`closed`는 `LOAD_TEST_SECONDS`(기본 120초)와 전체 `LOAD_TEST_MAX_SEARCHES`를 설정한다.
총 상한은 VU별로 나눠 적용하며 최대 1,000회다. 상한이 먼저 소진되면 threshold 실패로 표시한다.
이 결과는 안전하게 요청을 제한한 실행이지 전체 측정 시간을 채운 수용량 증거가 아니다.
`arrival`은 `LOAD_TEST_RATE_PER_MINUTE`를 사용한다. 검색별 제한은 `LOAD_TEST_TIMEOUT_SECONDS`(기본 120초)다.

### 측정값과 해석

| 관측 | 함께 볼 서버 지표 | 해석 주의점 |
|---|---|---|
| `search_admission_ms`, 제출 HTTP 상태 | API 지연, DB 풀/잠금, admission reject | 접수 지연과 실제 검색 완료 지연은 다르다. |
| `search_first_event_ms` | 이벤트 발행/구독, SSE active/오류 | 첫 이벤트는 큐 대기 상태일 수 있다. 실행 시작 지연이라고 단정하지 않는다. |
| `search_sse_observed_ms` p50/p95/p99 | 실행기 active/queued/rejected, 검색 단계별 시간, Python/DB/Redis 자원 | 이미지 제출 직전부터 완료 이벤트 수신까지의 같은 PC 시계로 잰 지연이다. UI 렌더링 시간은 제외한다. |
| `search_server_completion_ms` | 단계별 서버 타이머 | 상태 API 시각은 epoch **초**다. ms로 변환하지만 해상도는 1초이며 정밀 지연 비교에는 부적합하다. |
| SSE disconnect/reconnect/snapshot completion | Nginx 연결/timeout, SSE 레지스트리, Redis 이벤트 오류 | 최종 복구 성공과 전송 중단 없는 성공을 구분한다. |
| 완료 이벤트/초, 실패율, `dropped_iterations` | CPU/메모리/GC, DB/벡터 검색, 실행기 큐 | 연결 유지 시간인 `http_req_duration` 또는 사용자 세션 `iterations`를 검색 응답 시간/처리량으로 사용하지 않는다. |

기본 중단 조건은 인증/상관관계/응답 불확실성, SSE 완료 제한 초과, 비성공 terminal,
최종 API 불일치다. failed rate 5% 미만, 완료 1건 이상, deadline/budget exhaustion 0건을 검사한다.
모의 서버 통과는 운영 수용량이나 p95 SLO 통과의 증거가 아니다. 운영 메트릭 중단 기준은 첫 baseline 전에 확정한다.

## 검색 데이터 정리

1. 발생기를 중단하고 활성 검색이 terminal인지 확인한다. 정리 도구는 활성 검색을 암묵적으로 취소하지 않는다.
2. 개발 PC에서 `python tools/loadtest/cleanup_threads.py --manifest <path> --confirm-run <runId>`를 실행한다.
   계정 identity/스레드 제목 prefix/전체 메시지 페이지의 검색 상태를 확인한 뒤 일반 삭제 API를 사용한다.
   삭제 API가 파일을 지우고 스레드를 soft-delete한다. 이 단계는 여러 HTTP 요청이므로 원자적이지 않다.
3. 서버의 기존 DB/Redis 설정과 **실제 첨부 저장 루트** `CHAT_ATTACHMENT_LOCAL_BASE_PATH`를 사용한다.
   CLI 컨테이너에서는 해당 실제 저장소를 읽기 전용으로 마운트해야 한다. 빈 임시 폴더로 검사하지 않는다.

```text
java -jar weasel-load-fixture.jar audit-search RUN_ID COUNT /private/path/accounts.json
java -jar weasel-load-fixture.jar purge-search RUN_ID COUNT /private/path/accounts.json
```

audit는 데이터 변경 없이 삭제 예정 행 수를 출력한다. purge는 다시 검사하고 fixture 소유 결과/검색/
첨부/메시지/스레드/0잔액 지갑/계정만 트랜잭션으로 삭제한다. 실제 파일이 남았거나,
파일 소유 경로가 다르거나, symlink이거나, 다른 도메인의 FK 활동이 있으면 거부/롤백한다.
세션 폐기는 DB 트랜잭션에 속하지 않아 purge의 후반 실패 시 DB는 남고 세션만 폐기될 수 있다.
로그의 원인을 먼저 점검하고 SQL로 제약을 우회하지 않는다. 성공 후 재인증 불가와 잔여 데이터 여부를 확인하고 manifest를 폐기한다.

`purge-empty`는 계속 미사용 계정 전용이다. 시장 데이터, HNSW 인덱스, 운영 전체 테이블,
PK 시퀀스는 정리 대상이 아니다. 테스트 행 삭제의 일반 인덱스 반영은 PostgreSQL이 처리한다.

## 로컬 증거와 본 검색 부하를 시작하기 전 남은 조건

SSE 발생기 실제 실행/loopback 모의 API에서 4명 검색, 반복 검색의 연결 유지, Last-Event-ID 재연결과
snapshot 복구, SSE 완료 누락, 최종 identity 불일치, redirect 차단, 비-SSE 응답 거부 및 handshake 정지의 시간 제한을 검증했다.
별도의 Docker DB/Redis에서 활성 상태/잔여 파일 거부, 다른 도메인 FK 실패 시 전체 롤백 및 테스트 외 계정/이력 보존을 검증했다.
실제 검색 및 운영 파일/DB 정리는 아직 수행하지 않았다.

1. 실행기 변경의 PR/리뷰/사용자 머지 및 정상 릴리스. 실제 `executor_pool_core_threads`, `executor_pool_max_threads`가 각각 4인지 확인.
2. SSE 발생기와 검색 정리 도구의 변경 리뷰 및 실제 운영 경로 사전 점검.
3. 운영 메트릭 수집과 중단 기준을 baseline에 맞게 확정. 외부 AI 호출이 있는 경로는 요청 수/비용 상한도 정한다.
4. 새 계정/세션 발급 후 Nginx 예외 적용·확인. 4명부터 측정한다.

운영 전체 TRUNCATE, PK 시퀀스 초기화, 시장 데이터/HNSW 인덱스 삭제는 하지 않는다.
