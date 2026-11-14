# 로컬 모니터링

Windows에서 IDE로 실행하는 API·배치, 호스트 PostgreSQL, `compose.local.yaml`의 Redis 두 개를
별도 모니터링 Compose로 관찰한다. 애플리케이션을 컨테이너로 옮길 필요는 없다.
운영 Compose와 외부 알림 연결은 중앙 `deployment` 저장소에서 별도로 관리한다.

## 구성과 범위

| 대상 | 수집·저장 | 확인 화면 |
|---|---|---|
| Python 검색 HTTP·실행·단계·워커·진단 로그 | 검색 /metrics → Prometheus, JSON → Alloy/Loki | Grafana Python · 검색엔진 |
| API HTTP 요청, Tomcat, 검색 대기열, HikariCP | Actuator → Prometheus | Grafana Spring Boot |
| JVM 메모리, GC, CPU, 스레드 | Actuator → Prometheus | Grafana JVM |
| SSE 연결, 검색 결과별 종료 시간, 검색엔진 HTTP 호출 | 애플리케이션 계측 → Prometheus | Grafana Spring Boot |
| API·배치 JSON 파일 로그 | Alloy → Loki | Grafana 로그 · 슬로쿼리 |
| PostgreSQL 연결, 트랜잭션, 데드락, 임시 파일 | postgres_exporter → Prometheus | Grafana PostgreSQL |
| PostgreSQL DB 용량 | postgres_exporter 12시간 캐시 → Prometheus | Grafana PostgreSQL·PMM (같은 저장 데이터) |
| PostgreSQL 500ms 이상 실행 로그 | PostgreSQL jsonlog → Alloy → Loki | Grafana 로그 · 슬로쿼리 |
| 정규화된 SQL 실행 통계 | pg_stat_statements → PMM client | PMM Query Analytics |
| 세션·검색 Redis 가용성, 메모리, 처리량, 만료·퇴거 | redis_exporter → Prometheus | Grafana Redis |

알림 규칙은 Prometheus에서 평가하고 Grafana에서 발생 건수를 표시한다. 현재 외부 메시지는 보내지 않는다.
API 수집 불가, PostgreSQL·Redis 연결 불가, API 5xx 비율 5% 초과, Redis maxmemory 85% 초과,
DB 커넥션 풀 대기를 감시한다. 로컬 API·Redis를 의도적으로 끄면 관련 알림이 발생하는 것이 정상이다.

배치 마지막 성공 시각·수집 지연, 분산 추적, 호스트·컨테이너 자원 계측은 후속 구현 대상이다. Python 계측 연결은
[검색서버 모니터링 연결](SEARCH_MONITORING_ko.md)을 따른다.
배치는 one-shot이므로 상시 scrape 대상으로 두지 않았다. 후속 메트릭은 저장된 실행 결과를 기준으로
노출해야 한다.

## 준비

- PowerShell 7 이상, Python 3.10 이상, Docker Desktop의 Linux 컨테이너 모드, JDK 25, 로컬 PostgreSQL 15 이상.
- PostgreSQL `psql`이 PATH 또는 `C:/Program Files/PostgreSQL/*/bin/psql.exe`에 있어야 한다.
- 저장소 루트 `.env`의 `DB_LOCAL_URL`, `DB_LOCAL_USERNAME`, `DB_LOCAL_PASSWORD`가 유효해야 한다.
  프로세스 환경변수가 있으면 우선한다. 이 설정 스크립트는 localhost DB만 허용한다.
- 초기 DB 설정에는 로컬 PostgreSQL 관리 권한이 필요하다. Windows 서비스 재시작은 관리자 PowerShell에서 실행한다.
- API와 배치를 실행할 때 working directory를 저장소 루트로 지정한다.
- 모니터링 컨테이너의 메모리 상한 합계는 약 7.6GiB다. 실제 사용량은 부하에 따라 달라지며,
  여기에 애플리케이션·DB·Redis·Docker Desktop 자체 메모리가 추가된다.

## 첫 실행

저장소 루트의 관리자 PowerShell에서 실행한다. PostgreSQL 서비스 이름은 설치 환경에 맞춘다.

```powershell
docker compose -f compose.local.yaml up -d
./monitoring/local/Start-Monitoring.ps1 -ConfigurePostgres -PostgresServiceName postgresql-x64-18
```

DB 설정 전 `monitoring/local/runtime/postgres-settings-before.json`에 변경 대상의 기존 값을 저장한다.
`shared_preload_libraries`와 `log_destination`의 기존 항목은 유지하며 `pg_stat_statements`·`jsonlog`를 추가한다.
최초 설정 시 DB 재시작으로 기존 로컬 연결이 끊길 수 있다. 선택한 서비스의 data directory가 접속한
DB와 일치하는지 확인한 뒤 재시작한다. 관리자 권한 부족으로 실패해도 백업과 설정은 남는다.
서비스를 직접 재시작한 뒤 다음 명령으로 초기화를 마무리할 수 있다.

```powershell
./monitoring/local/Start-Monitoring.ps1 -ConfigurePostgres
```

로그 수집기를 켜고 슬로쿼리 기준을 500ms로 설정하며 I/O timing을 활성화한다.
별도 `weasel_monitor` 계정에는 `pg_monitor`, 통계 뷰 조회 권한을 부여하고 기본 읽기 전용·10초 statement timeout을 적용한다.
확장은 수집 연결 DB인 `postgres`에 생성한다. 통계는 DB 인스턴스 전체의 정규화된 쿼리를 포함한다.
PMM용 계정은 애플리케이션 테이블에 별도 읽기 권한을 부여받지 않는다.

다음으로 IDE에서 API를 `local` 프로필로 시작하거나 아래 명령을 실행한다.

```powershell
./gradlew.bat :weasel-api:bootRun --args='--spring.profiles.active=local'
```

모니터링 초기화 이후 API를 재시작해야 생성된 설정을 읽는다. 기본 API 포트가 8080이 아니면
`Start-Monitoring.ps1 -ApiPort 8081`처럼 지정한다. 이 옵션은 수집 대상 포트만 바꾸며 API 포트를 바꾸지는 않는다.

## 접속과 일상 사용

| 화면 | 주소 |
|---|---|
| 캐넥트 현황: 서비스 상태·요청·주요 자원·최근 오류 | http://localhost:3001/d/weasel-local |
| Spring Boot: HTTP·검색·SSE·외부 호출·Tomcat·DB 연결 풀 | http://localhost:3001/d/weasel-local-api |
| JVM: 메모리 사용·한도·GC·CPU·스레드·가동 시간 | http://localhost:3001/d/weasel-local-jvm |
| Python 검색엔진: HTTP·실제 검색·단계·워커·진단 로그 | http://localhost:3001/d/weasel-local-search-engine |
| PostgreSQL: DB별 연결·트랜잭션·캐시·잠금·임시 파일 | http://localhost:3001/d/weasel-local-postgres |
| Redis: 세션·검색 인스턴스별 메모리·처리량·연결·키 | http://localhost:3001/d/weasel-local-redis |
| 로그 · 슬로쿼리: 서비스·등급·검색어 필터와 DB 느린 실행 로그 | http://localhost:3001/d/weasel-local-logs |
| 알림 · 수집 상태: 발생·대기 알림과 수집 대상 상태 | http://localhost:3001/d/weasel-local-alerts |
| PMM 캐넥트 PostgreSQL 분석 → Query Analytics | http://localhost:8081/pmm-ui/graph/d/catchnext-pmm-postgres |
| Prometheus 수집 상태 | http://localhost:9090/targets |
| Prometheus 알림 | http://localhost:9090/alerts |

시작 스크립트가 여덟 대시보드를 `Weasel Local` 폴더에 등록하고 `admin`의 즐겨찾기에 추가한다.
로그인 홈은 **캐넥트 현황**이며 각 대시보드 상단 링크로 상세 화면을 이동한다. 기본 조회 범위는 최근 1시간,
자동 갱신은 15초다. PostgreSQL은 DB, Redis는 인스턴스를 선택할 수 있고 로그는 서비스·등급·검색어로 좁힌다.
슬로쿼리 패널은 PostgreSQL의 영어 `duration:`과 한국어 `실행시간:` 로그를 모두 조회한다.
로그 화면의 **로그 구분** 기본값은 `애플리케이션`이다. API·배치 로그와 일반 DB 계정의 기록을 보여주고,
`weasel_monitor` 계정은 `모니터링 SQL`, 계정 없는 PostgreSQL 기록은 `DB 시스템`으로 구분한다.
`전체`를 선택하면 모두 조회한다. 분류는 조회할 때 적용하므로 기존 로그에도 동작하며 원본 수집·보관은 유지한다.
서비스 로그와 슬로쿼리에 이 필터를 적용하고, PostgreSQL 경고·오류 패널에는 적용하지 않아 수집기 오류도 확인할 수 있다.
DB 자체가 남기는 체크포인트 기록은 `DB 시스템`, 모니터링 도구의 느린 조회는 `모니터링 SQL`에서 확인한다.
API 요청이 없으면 응답 시간 그래프가 비어 있을 수 있으며, 실행하지 않은 배치의 로그도 비어 있는 것이 정상이다.
알림 화면의 규칙은 Prometheus가 평가하므로 Grafana 자체 관리 알림 목록과 구분된다.
SQL별 실행 횟수·총 실행 시간 등 정규화된 쿼리 분석은 상단 **PMM DB · 쿼리 분석** 링크를 통해 확인한다.

### PMM PostgreSQL 분석

PMM 홈과 `admin` 즐겨찾기는 **캐넥트 · PostgreSQL 분석**으로 연결한다. 대시보드 원본은
`monitoring/pmm/dashboards/postgresql.json`이며 환경별 주소·서비스·DB·SQL 계정·데이터 소스 UID는
`Initialize-PmmDashboards.ps1`이 주입한다. `Start-Monitoring.ps1`에서도 이 스크립트를 실행한다.
파일을 수정한 뒤 대시보드만 재적용할 때는 다음 명령을 사용한다.

```powershell
./monitoring/local/Initialize-PmmDashboards.ps1
```

이 대시보드는 PMM의 기존 Metrics·ClickHouse를 사용하고, DB 크기만 로컬 Prometheus에서 읽는다. Percona 기본 제공 대시보드는
별도로 유지하며 수정하지 않는다. 캐넥트용 원본은 이 저장소가 관리하고 시작 시 재적용하므로,
UI에서 임시로 편집한 내용을 유지하려면 JSON 원본에 반영해야 한다.

- SQL 표와 상단 Query Analytics 링크는 `weasel-local-postgresql`, `DB_LOCAL_URL`의 DB,
  `DB_LOCAL_USERNAME` 계정으로 조회한다. PMM 내부 DB와 모니터링 계정의 SQL은 기본 분석 범위에서 제외된다.
  같은 계정을 사용하는 API·배치·수동 SQL은 함께 포함된다. PMM 왼쪽의 기본 QAN 메뉴는 이 필터를 보장하지
  않으므로, 캐넥트 분석에는 대시보드 상단 링크를 사용한다.
- SQL 표는 선택 기간의 총 실행 시간이 큰 정규화 SQL 20개를 표시한다. 실행 횟수, 총 실행 시간,
  `총 실행 시간 / 실행 횟수`의 가중 평균을 제공하며 다른 정렬과 상세는 QAN에서 확인한다.
  QAN은 주기적으로 집계되므로 즉시 반영되지 않을 수 있다.
- 10ms를 넘는 집계 기록 수를 실제 슬로쿼리 실행 건수처럼 표시하지 않는다.
  실제 500ms 이상 실행은 Grafana의 슬로쿼리 로그에서 확인한다. `pg_stat_statements` 기반 QAN에는
  실행별 바인드 값·쿼리 예제가 없으며 전체 실행의 p95/p99나 실행 계획을 보장하지 않는다.
- PMM 3.7.1의 pg_stat_statements 수집기는 이전·현재 통계를 `queryid`만으로 묶는다.
  같은 정규화 SQL이 여러 DB·계정에 존재하면 일부 행이 덮어써져 QAN에서 누락되거나 잘못 합산될 수 있다.
  계정·DB 화면 필터로 이미 발생한 수집 누락을 복원할 수는 없다. 정확한 원본은 PostgreSQL의
  `dbid`·`userid`·`toplevel`·`queryid`별 통계로 확인한다. QAN을 정산용 집계로 사용하지 않는다.
  근거: [PMM 3.7.1 수집기](https://github.com/percona/pmm/blob/v3.7.1/agent/agents/postgres/pgstatstatements/pgstatstatements.go).
- 연결·트랜잭션·데드락·테이블 정리 상태는 선택 DB 전체 기준이다. 테이블 행 수는 추정치이며 작은 테이블도
  제외하지 않는다. 자동·수동 VACUUM 시각 0은 `기록 없음`으로 표시한다. 기록 없음 자체가 장애를 뜻하지 않는다.
- WAL·체크포인트·가동 시간은 PostgreSQL 인스턴스 전체 기준이다. `queries-wal.yml`을 PMM client의
  `medium-resolution` 사용자 정의 수집 경로에 마운트해 `pg_stat_wal`을 조회한다. 기존 `pg_monitor`
  권한으로 읽으며 DB 설정 변경·재시작은 필요 없다. WAL 생성 바이트는 디스크 처리량이나 사용량과 다르다.
- PMM client의 Linux 자원은 Windows PostgreSQL 호스트 자원이 아니므로 캐넥트 화면에 포함하지 않는다.
  PMM 기본 OS·홈 대시보드는 PMM 자체 서비스와 Docker VM 지표를 포함할 수 있다.
- DB 용량은 `pg_custom_database_size_custom_bytes` 한 곳에서만 계산한다.
  `postgres/queries.yml`의 `cache_seconds: 43200`을 기존 postgres_exporter에 적용한다.
  최초 조회 후 12시간 동안 결과를 재사용하고, 만료 후 다음 수집(15초)에서 다시 계산한다.
  수집기 재시작 시 캐시는 사라져 최초 조회가 다시 실행된다. 패널은 캐시한 마지막 계산값을 표시한다.
  다른 저빈도 지표의 수집 주기는 유지한다.
  postgres_exporter와 PMM의 기본 `database` 수집기는 비활성화하고, PMM 3.7.1의 중빈도·저빈도 기본
  쿼리 파일을 `queries-medium.yml`·`queries-low.yml`로 대체해 용량 조회만 제거한다. 다른 지표와 WAL은 유지한다.
  PMM의 사용자 정의 수집 경로는 요청마다 exporter를 생성하므로 쿼리 캐시를 유지하는 별도 postgres_exporter를 사용한다.
  `--extend.query-path`는 현재 버전에서 지원하지만 deprecated이므로 exporter 버전 변경 시 캐시 동작을 확인한다.
  버전을 올릴 때는 중빈도·저빈도 기본 파일과 대체 파일의 차이를 확인한다.
  `Configure-PmmCollection.ps1`은 기존 에이전트 ID와 다른 설정을 유지하며 수집기 제외 옵션만 적용한다.
- Grafana의 DB 용량 패널은 기존 Prometheus를 사용하고, PMM의 DB 크기 패널도 `CatchNext Local Prometheus`
  데이터 소스를 통해 같은 값을 읽는다. 다른 PMM 패널은 기본 Metrics·ClickHouse를 유지한다.
  화면을 새로고침해도 PostgreSQL 용량 SQL을 추가 실행하지 않는다. 초기화 시 로컬 Compose 내부 주소를 주입한다.

PMM의 [PostgreSQL 사용자 정의 수집](https://docs.percona.com/percona-monitoring-and-management/3/install-pmm/install-pmm-client/connect-database/postgresql.html)과
PostgreSQL의 [통계 뷰](https://www.postgresql.org/docs/18/monitoring-stats.html)를 기준으로 한다.

### API와 JVM 지표의 의미

API·JVM 대시보드는 환경·서비스·인스턴스 필터를 제공하며 인스턴스별 값을 유지한다.
현재 수집 대상은 `weasel-api` 한 개다. API의 경로·HTTP 메서드 필터는 일반 HTTP 패널에만 적용한다.
일반 HTTP 처리량·응답 시간에서 Actuator와 `/api/v1/chart-search/stream` SSE 경로를 제외한다.
진행 중 HTTP 요청에는 SSE도 포함된다. SSE 연결 수는 API 프로세스별 등록 연결 수이며 로그인 사용자 수가 아니다.
`weasel.search.sse.duration`은 종료된 연결의 유지 시간이다. JVM Heap은 프로세스 전체 RAM과 다르고,
메모리 최대치 `-1`은 한도 미정이므로 한도 계산에서 제외한다.

API 첫 줄은 전체 요청 수·엔드포인트별 호출 수·엔드포인트별 평균 응답 시간을 나란히 표시한다.
비로그인 상태 확인용 `GET /api/v1/auth/me`도 컨트롤러 경로로 집계되므로 `UNKNOWN`이 아니라
`/api/v1/auth/me`로 표시된다. `UNKNOWN`은 등록된 컨트롤러 경로까지 도달하지 못한 요청을 뜻한다.
전체 요청 수 바로 아래에는 같은 필터를 적용한 5xx 응답 건수를 표시한다.
캐넥트 현황은 선택 기간의 전체 일반 API 5xx 건수·오류율을 표시하며 모든 인스턴스와 경로를 합산한다.
두 화면 모두 Actuator와 SSE를 제외하고, ERROR 로그 건수와 HTTP 5xx 응답 건수를 구분한다.
요청이 없는 구간에는 오류율을 계산하지 않는다. 기간 전체 오류율은 알림의 최근 평가 구간 비율과 다를 수 있다.
전체 요청 수와 엔드포인트별 패널은 선택한 인스턴스를 합산하며 경로·메서드 필터를 적용한다.
호출 수는 많은 순서로 표시하고 평균 응답 시간은 합산한 응답 시간 ÷ 합산한 요청 수로 계산한다.
그 아래 추이 그래프에서 요청량·5xx 오류율·경로별 평균·p95·p99를 확인한다.
카운터 증가량으로 계산한 건수는 수집 간격에 따른 추정치이며 정산용 집계가 아니다.
경로·메서드별 평균 응답 시간은 선택 기간의 총 응답 시간 ÷ 요청 수를 가로 막대로 표시하고,
느린 순서로 정렬한다. 요청이 없는 경로는 제외하며 막대 색상은 상대적인 비교용이다.
추이 그래프는 각 시점의 최근 수집 구간으로 계산하므로 선택 기간 전체 요약값과 다를 수 있다.
5xx 오류율 그래프는 작은 변화를 읽기 쉽게 축을 자동 확장하며 5% 알림 기준선을 표시한다.

로그 수준별 그래프는 Logback 이벤트의 발생률을 분당으로 환산한다. ERROR 이벤트 수는
실패한 HTTP 요청 수와 다르며 경로·메서드 필터를 적용하지 않는다.
최근 경고·오류 로그는 캐넥트 현황에서 서비스·환경을 기준으로 조회하고, 전체 애플리케이션 로그는
로그·슬로쿼리 대시보드에서 조회한다. Spring Boot 대시보드는 로그 수준별 발생률만 표시한다.
현재 Loki 스트림에는 Prometheus의 instance 라벨이 없으므로 인스턴스 필터는 적용하지 않는다.
운영에서는 인스턴스 로그 라벨을 연결해야 한다. 현황·로그 대시보드는 서비스와 메시지를 한 줄로 표시하며
로그 행을 클릭해 원본 메시지·스택 트레이스·추출 필드를 펼칠 수 있다. 원본 로그와 상세 필드는 유지한다.

JVM 상단에는 현재 가동 시간·시작 시각·CPU·Heap 사용량·사용률·최대 한도를 표시한다.
Heap 사용·확보량 그래프에서 최대 한도를 분리해 작은 사용량 변화를 읽을 수 있게 한다.
시스템 CPU는 JVM이 인식하는 시스템의 값이며 로컬에서는 개발 PC의 다른 작업도 포함한다.
GC 정지 시간 비율은 관측 시간 대비 pause 누적 시간이며 CPU 사용률이 아니다.
GC 발생·평균·최대 정지는 종류와 원인별로 구분한다. 그래프 범례의 최댓값은 화면에 조회된
표본의 최댓값이며 GC 타이머 자체의 최대 집계 구간과 구분한다.

`weasel.search.completion`은 요청 생성부터 결과 상태 전이까지의 시간을 기록한다. 대기열·재시도·복구 대기를
포함하며 SSE 전달과 이미지 삭제 후처리는 포함하지 않는다. `SUCCEEDED`, `FAILED`, `NEEDS_INPUT`을 구분하고
DB 트랜잭션 커밋 이후에만 반영한다. 롤백·진행 이벤트·Redis 이벤트 재전송은 결과 건수를 늘리지 않는다.
과거 DB 기록을 소급 집계하지 않으므로 프로세스 중단 직전의 계측 유실까지 보장하는 업무 집계가 아니다.

검색엔진 클라이언트는 기존 `RestClient.builder()`에 Spring의 `ObservationRegistry`를 연결한다.
타임아웃·재시도·요청 형식은 기존 계약을 유지한다. `http.client.requests`는 재시도 각각을 별도 호출로 기록하고,
HTTP 2xx 안에 담긴 업무 실패는 검색 결과 지표에서 확인한다. 요청 ID·사용자 ID·이미지 내용은 지표 라벨로 쓰지 않는다.
호출 전에는 외부 호출 시간 지표가 없으며, 요청이 없는 구간의 평균·백분위 그래프가 비어 있는 것은 정상이다.
Tomcat 상세 지표와 검색·외부 호출 히스토그램은 `app.monitoring.enabled=true`일 때 환경 공통으로 활성화한다.

Grafana·PMM의 사용자 이름은 `admin`이다. 각각의 임의 생성 비밀번호는
`monitoring/local/runtime/monitoring.env`의 `GRAFANA_PASSWORD`, `PMM_PASSWORD`에 있다.
PMM 브라우저 접속은 이 PC에서만 열리는 `http://localhost:8081`을 사용한다. 컨테이너 간 에이전트 통신과
관리 스크립트는 기존 HTTPS 8443을 사용한다. 운영에서는 도메인과 신뢰된 HTTPS 인증서를 적용한다.
런타임 폴더에는 비밀번호와 토큰이 있으므로 Git에 포함하거나 공유하지 않는다.
PMM은 내부 DB가 안전하게 종료되도록 최대 5분의 종료 유예 시간을 둔다.

```powershell
# 기존 설정과 볼륨을 재사용한다. API는 IDE에서 별도로 실행한다.
./monitoring/local/Start-Monitoring.ps1

# 모니터링 컨테이너만 중지한다. API·PostgreSQL·Redis와 이력 볼륨은 유지한다.
./monitoring/local/Stop-Monitoring.ps1
```

Redis는 `compose.local.yaml`의 로컬 비밀번호 없는 인스턴스를 대상으로 한다. 기본 포트는 6379·6380이다.
다른 포트를 사용하면 `runtime/monitoring.env`의 `MONITORING_REDIS_PORT`, `MONITORING_SEARCH_REDIS_PORT`를 지정한다.
이 값은 재초기화 시 보존된다. 원격·TLS·인증 Redis 연결은 이 로컬 기본 구성의 범위에 포함하지 않는다.

## 검증

API를 시작한 다음 실행한다.

```powershell
./monitoring/local/Test-Monitoring.ps1 -GenerateTraffic
./monitoring/local/Test-DashboardQueries.ps1
./monitoring/local/Test-PmmDashboards.ps1
./monitoring/local/Test-LogFilters.ps1
./monitoring/local/Test-PostgresLogRetention.ps1
```

이 명령은 구성 문법, 메트릭 익명 접근 거부와 인증 접근, JVM·Tomcat·검색 메트릭, Grafana 데이터 소스·여덟 대시보드·홈 설정,
전체 scrape 대상, DB·Redis 연결, 보관 기간 내 API 로그를 검사한다. `-GenerateTraffic`은 공개 ping API를 5번 호출하고
읽기 전용 `pg_sleep(0.6)`·`current_setting` 조합의 전용 SQL을 실행해 통계와 Loki 슬로쿼리 로그까지 확인한다.
다른 DB·계정의 일반 대기 쿼리와 정규화 ID가 겹치지 않도록 SQL 구조를 구분하며 업무 데이터는 변경하지 않는다.
PMM에 로컬 서비스가 하나만 등록되어 있고 PostgreSQL exporter와 pgstatements QAN agent가 모두 `Running`인지도 검사한다.
`-GenerateTraffic`에서는 이번 실행의 고유한 로그 표시와 쿼리 통계 증가를 확인하고, PMM 분석 API에서
최근 15분의 `pg_sleep` 실행 통계를 조회한다. PMM은 수집 주기가 있으므로 저장된 결과가 나타날 때까지 기다린다.
`Test-DashboardQueries.ps1`은 대시보드 원본의 모든 조회식을 All 필터로 실행하여 Prometheus·Loki 문법과
실행 오류를 검사한다. 호출이나 알림이 없는 패널은 실패 대신 빈 패널 목록으로 표시한다.
`Test-PmmDashboards.ps1`은 PMM 홈 설정, 모든 캐넥트 PMM 메트릭 조회와 WAL 수집, 테이블별 중복·누락,
SQL 실행 횟수·평균·누적 시간의 일치, 같은 필터의 QAN 조회를 검사한다. 로컬 API가 실행 중이고
수집 주기가 지난 뒤 사용한다. UI의 테이블 변환과 링크 이동은 브라우저에서도 확인한다.
`Test-LogFilters.ps1`은 애플리케이션·모니터링 계정으로 읽기 전용 600ms 대기 SQL을 각각 실행하고,
서비스 로그와 슬로쿼리에서 계정별 분류·전체 조회가 원본 두 기록을 정확히 보존하는지 확인한다.
`Test-PostgresLogRetention.ps1`은 임시 파일로 만료 로그 삭제, 현재 사용 파일·최근 파일·다른 파일 보호,
잘못된 경로 정보의 삭제 차단, 미리보기와 반복 실행을 검사한다. 실제 PostgreSQL 로그를 삭제하지 않는다.
Gradle API 테스트의 파일 로그는 `weasel-api/build/test-logs`에 기록해 로컬 API 로그 수집과 분리한다.

알림 규칙의 별도 회귀 검증:

```powershell
docker run --rm --mount "type=bind,src=$PWD/monitoring,dst=/monitoring,readonly" --entrypoint /bin/promtool prom/prometheus:v3.14.0 test rules /monitoring/local/prometheus/alerts.test.yml
```

Grafana 대시보드 원본은 `monitoring/grafana/dashboards/*.json`이며 시작 시 로컬 설정으로 생성해 자동 등록한다.
생성 결과는 `monitoring/local/runtime/rendered`에 위치한다.
Docker Desktop 파일 이벤트 누락을 피하기 위해 30초 주기로 파일 변경을 확인한다.
화면에서 변경한 내용은 원본 파일로 반영해야 유지된다. 데이터가 없을 때는 `/targets`부터 확인한다.
API `401` 오류는 초기화 이후 재시작 여부·working directory·API 포트를 확인한다.
Alloy 파일 접근 오류는 Docker Desktop에서 PostgreSQL 로그 디렉터리에 접근 가능한지 확인한다.
PostgreSQL 로그 시각은 DB의 `log_timezone`을 읽어 파싱한다. 시간대가 바뀌면 시작 스크립트를 다시 실행한다.

## 확정한 로컬 정책

이 절은 개발 PC에만 적용한다. 운영 서버의 정책을 확정한 것으로 해석하지 않는다.

### 수집 주기와 로그 수준

| 항목 | 기준 |
|---|---|
| API·JVM·PostgreSQL 일반 지표·Redis 두 개 | Prometheus 15초 수집 |
| Prometheus 알림 조건 평가 | 15초 |
| PMM 메트릭 | 기본 고빈도 5초·중빈도 10초·저빈도 60초 유지 |
| DB 용량 계산 | 최초 계산 후 12시간 캐시, 수집기 재시작 시 재계산 |
| Grafana 화면 갱신 | 기본 15초, 수집 주기와 별개 |
| Alloy 새 로그 파일 탐색 | 5초, 발견한 파일의 추가 기록은 계속 수집 |
| API·배치 로그 수준 | 기존 INFO 기본값 유지, DEBUG·TRACE 상시 활성화 안 함 |
| 전체 SQL 기록 | 기존 비활성 상태 유지 |
| PostgreSQL 슬로쿼리 | 500ms 이상 |

로그 수준·Hibernate 전체 SQL 출력은 별도 활성화 설정을 추가하지 않는다. PostgreSQL의
`log_statement=none`, `log_duration=off`, SQL 샘플링 비활성 상태를 유지한다.
API 응답 시간 등 카운터·타이머는
요청 처리 중 누적되고, Prometheus가 그 값을 주기적으로 읽는다.

### 보관과 중지·재시작

- 로컬 보관 기간은 API·배치 원본 로그, PostgreSQL 원본 로그, Loki, Prometheus, PMM 모두 3일로 설정한다.
  기존 용량 상한을 유지하며 Loki·PMM·PostgreSQL 원본에는 별도 용량 강제 삭제 장치를 추가하지 않는다.
- Prometheus는 3일 또는 2GB 중 먼저 도달하는 기준으로 이력을 정리한다. 저장 블록·WAL 때문에
  2GB가 전체 디스크 사용량의 엄격한 상한은 아니다. Loki는 72시간이며 compactor가 비동기로 정리한다.
- PMM은 `PMM_DATA_RETENTION=72h`로 메트릭과 Query Analytics 모두 3일을 사용한다.
  PMM 3.7.1의 QAN은 시작 시와 24시간마다 날짜 단위 파티션을 정리하므로 정확히 72시간째 삭제되는 것은 아니다.
  근거: [QAN 삭제 실행 주기](https://github.com/percona/pmm/blob/v3.7.1/qan-api2/main.go),
  [날짜 단위 파티션 정리](https://github.com/percona/pmm/blob/v3.7.1/qan-api2/db.go).
- API·배치 파일 로그는 20MB 단위 회전, 3일·200MB 한도를 사용한다. 시작 시에도 기존 보관 로그를 정리한다.
  일 단위 회전 이력 기준이며, 실행 중인 현재 로그 파일은 유지한다. 설정 변경은 다음 애플리케이션 시작에 반영된다.
- PostgreSQL 원본 로그는 `Start-Monitoring.ps1` 실행 시 `Clear-PostgresLogs.ps1`이 정리한다.
  DB에서 확인한 로그 경로와 초기화 경로가 일치해야 하며, 기본 파일명 `postgresql-%Y-%m-%d_%H%M%S.log`의
  `.log`·`.json`·`.csv` 파일 중 마지막 기록 후 72시간이 지난 닫힌 파일만 삭제한다.
  `current_logfiles`의 현재 사용 파일, 링크, 하위 폴더와 다른 파일은 삭제하지 않는다.
  Windows 예약 작업은 등록하지 않는다. 계속 켜둔 상태에서는 다음 시작 또는 수동 정리 전까지 오래된 원본이 남을 수 있다.
  삭제 대상 미리보기는 `./monitoring/local/Clear-PostgresLogs.ps1 -WhatIf`로 실행한다.
- Docker 컨테이너 자체 진단 로그는 기존 `10MB × 3개` 용량 회전을 유지한다. Grafana에서 보는 수집 로그의
  3일 보관과는 별개다. 모니터링 중지만으로 DB 설정이나 DB 로그가 원복되지는 않는다.
- `Stop-Monitoring.ps1`은 컨테이너만 중지한다. 대시보드·사용자 설정과 수집 이력의 named volume은 유지하며,
  재시작 시 이어서 사용한다. DB 원본은 PostgreSQL 로그 디렉터리, API·배치 원본은 각 실행 위치의 `logs`에 남는다.
  3일 보관은 수집 이력에 적용하며 대시보드 정의·계정·수집기 설정을 3일 후 삭제하지 않는다.

### 자원과 접근

| 컨테이너 | RAM 상한 |
|---|---:|
| Prometheus | 1GiB |
| Grafana | 512MiB |
| Loki | 768MiB |
| Alloy | 384MiB |
| postgres_exporter | 192MiB |
| Redis exporter | 각각 128MiB |
| PMM server | 4GiB |
| PMM client | 512MiB |

상한을 유지한다. 합계 약 7.6GiB는 예약량이나 실제 사용량이 아니며, 메모리를 낮추기 위한 추가 튜닝은 하지 않는다.

- 모든 공개 포트는 `127.0.0.1`에 바인딩한다. exporter는 호스트에 포트를 공개하지 않는다.
- Grafana·PMM 로그인과 로컬 임의 비밀번호를 유지한다. 비밀번호·토큰과 생성 설정은 Git에서 제외한다.
- API 메트릭은 `app.monitoring.enabled=true`일 때 전용 계정으로 조회할 수 있다. 비활성화 상태는 403으로 차단한다.
  `prometheus` 계정은 메트릭 GET에만 사용하며 애플리케이션 로그인 권한을 제공하지 않는다.
- 로컬에서는 알림 상태만 표시하고 외부 알림 수신처를 연결하지 않는다.
- SQL 바인드 파라미터 로그는 끄지만 SQL에 직접 작성한 리터럴과 애플리케이션이 기록한 메시지는 로그에 남을 수 있다.
  사용자 ID·검색 요청 ID·SQL 원문은 Prometheus/Loki 인덱스 라벨로 사용하지 않는다.
  애플리케이션 전체 로그의 민감정보 점검·마스킹은 이번 로컬 작업 범위에서 제외했다.
- DB 설정 복구가 필요하면 백업 JSON의 값과 현재 설정을 비교한 뒤 관리자가 해당 항목만 복구한다.
  `shared_preload_libraries`·`logging_collector` 변경에는 DB 재시작이 필요하다.

## 중앙 배포로 확장할 때

운영 인증·네트워크·볼륨·보관 기간·알림 전달은 중앙 배포에서 구성한다. 검증한 도구 버전과
메트릭·로그 계약은 일치시키고, 대시보드·알림 파일은 단일 원본의 특정 버전을 가져오도록 연결한다.
공용 대시보드·알림 원본은 `monitoring/render.py`로 환경 값을 주입한다. 상세 계약은
[운영 모니터링 연동 계약](PRODUCTION_MONITORING_ko.md)을 따른다. 로컬 Compose·수집 설정은 운영에 그대로 복사하지 않는다.
블루·그린 인스턴스별 수집 대상·라벨, 배포 전후 알림 처리, 운영 인증과 외부 알림 수신처는 중앙 배포에서 구성한다.
Windows 호스트를 Docker VM의 Linux node_exporter로 측정하는 구성은 사용하지 않는다.
운영 Linux의 node_exporter/cAdvisor, 배치 업무 지표와 외부 가용성 검사를 그 환경에 맞춰 추가한다.
Python 검색 지표·대시보드·알림은 공용 원본을 재사용하고 운영 수집 대상을 연결한다.
