# Python 검색서버 모니터링 연결

검색 레포의 `DOCS/ko/monitoring/MAIN_SERVER_INTEGRATION_ko.md` 계약과 제공된 대시보드·알림을
기반으로 공통 스택에 연결한다. 계측 구현과 지표 의미는 검색 레포가 관리하고, 이 저장소는 수집 연결과
공용 대시보드·알림을 관리한다. 변경 시 지표 이름·단위·라벨 계약을 먼저 맞춘다.
Spring은 모니터링 데이터를 중계하지 않는다. PostgreSQL·두 Redis 수집기는 기존 것을 재사용한다.

## 로컬 연결

검색서버는 하나의 Uvicorn 프로세스로 실행하고 다음 값을 주입해야 한다.

```dotenv
MONITORING_ENABLED=true
MONITORING_USERNAME=prometheus
MONITORING_PASSWORD=<검색 전용 수집 비밀번호>
MONITORING_JSON_LOGS=true
MONITORING_LOG_FILE=logs/search-engine.json
```

검색서버가 활성화된 상태에서 서버 저장소 루트의 PowerShell 7에서 실행한다.

```powershell
./monitoring/local/Connect-SearchMonitoring.ps1 -SearchRoot C:/project/catchnextmoving/analyze -PasswordFile C:/project/catchnextmoving/analyze/.run/search-monitoring-password
./monitoring/local/Start-Monitoring.ps1
./monitoring/local/Test-SearchMonitoring.ps1 -GenerateTraffic
```

기본 검색 레포 경로는 서버 저장소 기준 `../../analyze`, 기본 포트는 8000, 기본 비밀번호 파일은
검색 레포의 `.run/search-monitoring-password`다. 환경에 따라 `-SearchRoot`, `-PasswordFile`, `-Port`,
`-Username`을 지정한다. 이 파일의 생성·검색서버 환경 주입은 검색서버 실행 담당자가 한다.
연결 스크립트는 실제 인증과 로그 파일 존재를 확인하고 비밀번호를 Git에서 제외된
`monitoring/local/runtime/search-engine-password`로 복사한다. 검색 코드·환경 파일·프로세스는 수정하지 않는다.
비밀번호를 변경하면 검색서버 설정을 적용한 뒤 연결 스크립트를 다시 실행한다.

연결 상태는 기존 runtime 환경 파일에 저장되어 다음 `Start-Monitoring.ps1`에서도 유지된다.
검색 연결 전에는 수집 job과 Alloy 파일 소스를 추가하지 않는다. 연결 해제는 runtime 환경 파일의
`SEARCH_MONITORING_ENABLED=false` 설정 후 다시 시작한다. 대시보드 원본과 기존 이력은 유지한다.
검색서버가 꺼져 있거나 인증 설정을 잃은 상태에서는 연결된 target의 수집 실패가 표시된다.
현재 실행 프로세스에만 주입한 검색 환경변수는 재시작 시에도 같은 값으로 주입해야 한다.

| 항목 | 값 |
|---|---|
| 수집 | `GET /metrics`, HTTP Basic, 15초 주기·5초 제한 |
| Docker에서 호스트 접근 | `host.docker.internal:<포트>` |
| 메트릭 라벨 | `job=search-engine`, `service=search-engine`, `environment=local` |
| instance | `host.docker.internal:<포트>` — Prometheus와 Loki 동일 |
| 로그 마운트 | 검색 레포의 `logs` → Alloy `/var/log/search-engine`, 읽기 전용 |
| 로그 시각·단계 | JSON `@timestamp`, `level` |

검색 진단 스트림은 HTTP·검색·단계·멱등성 이벤트다. 기존 Uvicorn/일반 애플리케이션 로그 전체를
수집하는 설정은 아니다. `request_id`는 JSON 조회 필드로 보존하며 인덱스 라벨로 만들지 않는다.
수집된 Prometheus/Loki 이력에는 기존 3일 정책이 적용된다.
**Python 원본 파일은 검색서버의 10MiB × 백업 3개 정책**이다. 원본도 3일로 통일하려면 검색 레포에서
시간 기준 보관을 구현해야 한다. 이 연결에서 별도 예약 작업이나 원본 삭제 작업을 추가하지 않는다.

## 대시보드와 알림

`08 · Python · 검색엔진`의 UID는 `<DASHBOARD_PREFIX>-search-engine`이다. 로컬 주소는
`http://localhost:3001/d/weasel-local-search-engine`이며 공용 생성기로 운영 환경에도 생성한다.
기존 대시보드 상호 링크·즐겨찾기와 캐넥트 현황의 검색 수집 상태, 통합 로그 서비스 필터에 연결한다.

- HTTP: 전체/엔드포인트별 호출 수, 엔드포인트별 평균 응답 시간, 요청률·상태 코드·p95·응답 크기.
- 실제 검색: 결과 상태, 실행·단계별 p95, 단계 예외, 워커 사용률·대기, 후보·반환 결과 개수.
- 진단: 멱등성, 경고, 점진적 검색 오류 코드, 펼쳐서 확인하는 JSON 로그. 로그 패널은 기본 경고·오류만
  표시하며 상단 로그 수준에서 INFO/전체로 전환한다. INFO 수집은 정상 실행 흐름 추적을 위해 유지한다.
  로그의 severity와 별개인 도메인 경고는 경고 코드 패널에서 확인한다.
- 자원: Linux 프로세스 CPU/RSS와 Python GC. Windows의 CPU/RSS 부재는 정상적인 플랫폼 제한이다.

HTTP 시도에는 재시도와 캐시 재사용이 포함되며 실제 검색 실행 수와 다르다. 중첩 단계 p95를 합산하지
않고, `increase`로 계산한 기간 건수는 scrape 간격을 보정한 추정치다. 첫 이벤트 전에는 해당 라벨의
시계열이 없을 수 있다. 관측되지 않은 오류·멱등성·후보 조회를 무조건 0으로 채우지 않는다.

기존 Prometheus 규칙 파일에 다음 세 규칙을 환경별 접두사로 생성한다.

- 검색 메트릭 수집 실패 2분 지속.
- 5분 동안 최소 20 HTTP 시도, 5xx 비율 5% 초과가 5분 지속.
- 5분 동안 흐름별 최소 20 실제 검색, `failed|error` 비율 5% 초과가 5분 지속.

`needs_clarification`, `invalid_request`, `not_found`는 기술적 실패에서 제외한다. 인스턴스·환경·배포 슬롯을
보존하며 외부 알림은 보내지 않는다. `up=1`은 DB/Redis 준비 완료를 보장하지 않는다.
운영 임계값·수신처와 배포 중 대상 갱신은 중앙 배포에서 확정한다.

## 검증

`Test-SearchMonitoring.ps1 -GenerateTraffic`은 이미지·프롬프트·시장 조건이 없는 내부 확인 요청을
보낸다. 로컬 해석과 `needs_clarification` 응답만 사용하여 OpenAI·시장 조회·Redis 조정·Spring 데이터
변경 없이 HTTP·실제 검색·단계 메트릭 및 같은 요청 ID의 Loki 로그를 확인한다.
이 검증은 실제 이미지 검색의 품질·후보/재정렬/OpenAI 성능 검증을 대신하지 않는다.

공용 원본을 생성한 다음 규칙 검증을 실행한다.

```powershell
docker run --rm --network none --mount "type=bind,src=$PWD/monitoring,dst=/monitoring,readonly" --entrypoint /bin/promtool prom/prometheus:v3.14.0 test rules /monitoring/prometheus/search-engine.test.yml
./monitoring/local/Test-DashboardQueries.ps1
```

운영에서도 동일 대시보드·규칙을 사용한다. 실제 내부 주소·비밀 파일 마운트·stdout 수집·복제본별
라벨·로그 보관은 중앙 배포에서 구성하며 Windows 경로를 복사하지 않는다. 수집 대상 하나당 웹서버
프로세스 하나라는 현재 Python 계측 제약을 유지한다.
