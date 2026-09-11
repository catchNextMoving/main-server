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

`tools/loadtest/nginx-exemption.py`는 서버 운영자가 sudo로 실행하는 임시 도구다. 아직 실제 적용되지 않았다.
SSH에서 확인된 발생기 주소는 `172.30.1.9`이며, HTTP에서 실제 적용됐는지는 아래 응답 헤더로 확인해야 한다.

```bash
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py enable --ip 172.30.1.9 --minutes 30
sudo python3 /home/wcwdfu/loadtest-fixture-preflight/nginx-exemption.py disable
```

적용은 실제 부하 실행 직전에 한다. 기본 30분, 최대 60분 뒤 root 소유 복구 스크립트를 systemd timer로 실행한다.
일반 API 제한만 정확한 `/32`에 대해 제외하고 OAuth 제한은 그대로 둔다. 나머지 IP는 기존 10 req/s, burst 20 제한을 유지한다.
기존 shared-memory zone의 key를 바꾸지 않고 임시 zone을 사용한다. 설정 검사 실패 시 원본을 복원한다.
IP 허용 규칙 자체는 `/run`에만 저장하므로 서버 재부팅 시 사라져 일반 IP 제한으로 돌아간다.
재부팅으로 transient timer가 사라졌다면 `disable`로 남은 설정/상태를 정리한다.
동시 적용/복구는 파일 잠금으로 차단하며, 복구 중 reload가 실패해도 같은 명령으로 재시도할 수 있다.

개발 PC에서 도메인/TLS를 유지한 내부주소 연결의 응답 헤더 `X-Catchnext-Loadtest-Exempt: 1`을 확인한다.
0이면 중단하고 NAT 경로를 확인한다. X-Forwarded-For 위조로 예외를 만들지 않는다.
예외가 활성화된 동안 Nginx 수정·배포를 하지 않는다. 중간에 다른 변경이 생기면 복구 도구는
IP 허용 파일을 제거하고 현재 설정의 검사/reload를 시도하되, 원본으로 덮어쓰지 않고 운영자 조정을 요청한다.
설정 검사/reload 자체가 실패하면 실행 중인 Nginx에는 이전 설정이 남을 수 있으므로 로그와 응답 헤더를 확인해야 한다.

## 본 검색 부하를 시작하기 전 남은 조건

1. 실행기 변경의 PR/리뷰/사용자 머지 및 정상 릴리스. 실제 `executor_pool_core_threads`, `executor_pool_max_threads`가 각각 4인지 확인.
2. 검색 업로드 → SSE/최종 상태 → 결과 확인까지의 부하 스크립트와, 검색 후 파일/DB 정리 도구 구현·검증.
3. 운영 메트릭 수집과 중단 기준을 baseline에 맞게 확정. 외부 AI 호출이 있는 경로는 요청 수/비용 상한도 정한다.
4. 새 계정/세션 발급 후 Nginx 예외 적용·확인. 4명부터 측정한다.

지금의 `purge-empty`는 미사용 계정만 정리한다. 검색 이력이 있으면 FK 때문에 실패하도록 설계했다.
검색 후 정리는 활성 검색 해소, 첨부파일 삭제 확인, 결과/검색/메시지/스레드 등 FK 순서의 manifest 기반 삭제를 별도로 검증해야 한다.
운영 전체 TRUNCATE, PK 시퀀스 초기화, 시장 데이터/HNSW 인덱스 삭제는 하지 않는다.
