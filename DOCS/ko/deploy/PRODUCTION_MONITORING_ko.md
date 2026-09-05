# 운영 모니터링 연동 계약

서버 저장소는 애플리케이션 계측·인증·로그 형식과 Grafana/PMM 대시보드·Prometheus 알림 원본을 관리한다.
중앙 `catchNextMoving/deployment` 저장소는 이 원본의 특정 커밋 SHA를 가져와 환경 값을 주입하고,
운영 Compose·수집 대상·네트워크·인증 정보·보관 정책·알림 전달을 구성한다.
로컬의 3일 보관, 용량 상한, Windows 경로와 정리 스크립트를 운영 정책으로 복사하지 않는다.

## 애플리케이션 설정

| 변수 | 기본값 | 중앙 배포에서 지정할 값 |
|---|---|---|
| `MONITORING_ENABLED` | `false` | 수집할 API에 `true` |
| `MONITORING_PASSWORD` | 없음 | Prometheus와 API에 같은 비밀 값 주입 |
| `MONITORING_ENVIRONMENT` | `prod` | 대시보드·수집 라벨과 같은 환경 이름 |
| `MONITORING_INSTANCE` | `HOSTNAME`, 없으면 `unknown` | 로그에서 식별할 실행 단위. 예: `weasel-api-blue` |
| `DEPLOYMENT_SLOT` | API `unknown`, 배치 `single` | API `blue`/`green`, 배치 `single` |

`prod` API의 `/actuator/prometheus`는 기존 애플리케이션 내부 포트에서 제공한다.
활성화 시 `prometheus` 계정의 HTTP Basic 인증으로 GET만 허용한다. 잘못된/없는 인증은 401,
애플리케이션 로그인 세션은 메트릭 권한을 제공하지 않는다. 비활성화 상태는 403으로 차단하며,
활성화했는데 비밀번호가 비어 있으면 애플리케이션 시작을 거부한다.
중앙 배포는 신뢰하는 내부 수집 경로에만 연결하고 공개 Nginx 경로에 Actuator를 추가하지 않는다.
관리 포트·Actuator 기본 경로를 변경하는 구성은 현재 계약에 포함하지 않는다.

활성화하면 서버 HTTP·검색엔진 HTTP·검색 완료 시간의 히스토그램과 Tomcat 상세 지표도 켜진다.
서비스 라벨은 `weasel-api`다. 사용자·요청 ID나 원본 URL을 새 메트릭 라벨로 추가하지 않는다.
`/actuator/health/liveness`, `/actuator/health/readiness`와 기존 배포 health 판정 계약은 유지한다.

API·배치의 `prod` 로그는 표준 출력의 Logstash JSON 한 줄 형식이다.
`@timestamp`, `level`, `message`, `logger_name`, 예외의 `stack_trace`와
`service`, `environment`, `instance`, `deployment_slot`을 제공한다.
메시지 줄바꿈과 예외 스택은 JSON 내부에 이스케이프된다. 운영 파일 로그 보관 정책은 추가하지 않는다.
배치는 one-shot 실행을 유지하며 상시 Actuator 수집 대상으로 추가하지 않는다.

## 공용 원본 생성

| 원본 | 생성 결과 |
|---|---|
| `monitoring/grafana/dashboards/*.json` | `grafana/dashboards/*.json` — 8개 대시보드 |
| `monitoring/prometheus/alerts.yml` | `prometheus/alerts.yml` |
| `monitoring/pmm/dashboards/postgresql.json` | `pmm/dashboards/postgresql.json` |

`monitoring/render.py`는 Python 3.10 이상과 표준 라이브러리만 사용한다. 네트워크 접속이나
서버 설정 변경 없이 파일을 생성한다. `monitoring/production.example.json`을 중앙 저장소의
실제 설정으로 대체해서 실행한다. 예시 주소·DB 이름·PMM UID는 사용할 수 있는 운영 값이 아니다.

```sh
python monitoring/render.py --config /path/to/production.json --output /path/to/rendered --components grafana alerts pmm
```

- `ENVIRONMENT`: 모든 주 Grafana 쿼리와 알림의 환경 범위. `All`을 선택해도 다른 환경을 합산하지 않는다.
- `DASHBOARD_PREFIX`: 환경별 주 Grafana UID와 상호 링크. 로컬은 기존 `weasel-local`을 유지한다.
- `PMM_URL`, `GRAFANA_URL`: 사용자가 브라우저로 접근하는 각 서비스의 기본 주소.
- `MONITOR_USERNAME`: PostgreSQL 로그에서 모니터링 SQL을 분리할 전용 DB 계정. 해당 계정을 수집기에 공통 사용한다.
- `ALERT_PREFIX`: 환경별 알림 이름 접두사. 임계값은 원본의 시작 기준이며 운영 알림 정책 확정은 중앙 배포에서 한다.
- PMM용 `METRICS_UID`, `CLICKHOUSE_UID`: 해당 PMM의 Metrics/ClickHouse 데이터 소스 UID.
- PMM용 `APP_METRICS_UID`: 주 Prometheus를 가리키는 PMM 데이터 소스 UID. DB 용량 캐시 재사용에 필요하다.
- PMM용 `SERVICE_NAME`, `DATABASE`, `USERNAME`: PMM 등록 서비스 이름과 실제 애플리케이션 DB·SQL 계정.

주 Grafana에는 데이터 소스 UID `prometheus`, `loki`가 필요하다. URL과 접근 인증은 중앙에서 지정한다.
생성된 주 Grafana JSON은 파일 provisioning 경로에 마운트하고, 생성된 규칙은 Prometheus `rule_files`에 연결한다.
PMM은 등록된 데이터 소스 UID를 확인한 뒤 `--components pmm`으로 따로 생성·등록할 수 있다.
PMM 대시보드 UID는 `catchnext-pmm-postgres`이며 하나의 PMM에 이 대시보드 한 개를 등록하는 구성을 전제로 한다.
PMM의 기본 대시보드를 수정하지 않는다. 서로 다른 환경은 별도 PMM 인스턴스로 분리하거나 UID 계약을 먼저 확장한다.

로컬도 `monitoring/local/render.json`과 같은 생성기를 사용한다. 시작 시
`monitoring/local/runtime/rendered`를 다시 만들며, 로컬 PMM 초기화에서 발견한 UID·DB 정보를 추가한다.
생성 파일은 수정 원본이 아니다. 공용 원본을 수정하고 다시 생성한다.
대시보드는 API 이미지 안에 넣지 않으며, 중앙 저장소에서 검증한 서버 저장소 SHA를 고정해 가져온다.

## 수집 라벨과 블루·그린

모든 주 Prometheus target에 `environment` 라벨을 붙인다. `external_labels`만 지정하면
로컬 저장 쿼리의 라벨이 되지 않으므로 `static_configs.labels` 또는 relabeling으로 지정해야 한다.

| job | 추가 식별자 |
|---|---|
| `search-engine` | `service=search-engine`, 독립 프로세스별 `instance`, 필요 시 `deployment_slot` |
| `weasel-api` | `service=weasel-api`, 서로 다른 `instance`, `deployment_slot=blue/green` |
| `postgres` | 대상 DB 인스턴스를 구별하는 `instance` |
| `redis` | `service=redis-session` 또는 `redis-search`, 서로 다른 `instance` |
| `prometheus`, `loki`, `alloy` | `environment`, 대상별 `instance` |

Prometheus의 `instance`는 중앙의 target 라벨로 관리한다. 애플리케이션 공통 메트릭 태그에는 넣지 않는다.
로그의 `MONITORING_INSTANCE`와 동일한 이름을 사용하면 화면 간에 실행 단위를 비교할 수 있다.
API/JVM 화면에서 인스턴스별로 필터링하며, 현황의 전체 요청 수·힙 사용량은 선택 환경의 합계다.
API 상태 패널은 각 인스턴스를 표시한다. 오류율 알림은 인스턴스별로 평가하므로 정상 blue의 많은
요청이 실패하는 green의 오류를 희석하지 않는다.

중앙에서는 활성 서비스 주소 하나만 scrape하지 않고, 전환 중 실행 중인 blue/green 각각을 직접 수집한다.
정상 종료 후에는 해당 대상을 제거하고, 배포에 따른 의도적인 중단의 알림 처리도 배포 절차와 맞춘다.
대상 등록 자체가 누락된 상태와 외부 사용자 관점의 장애는 이 규칙만으로 보장하지 않으므로
중앙 수집 대상 검증·외부 가용성 검사는 별도로 구성한다.

## 로그·PostgreSQL·PMM 연결

운영 Alloy는 API/배치 컨테이너 표준 출력과 PostgreSQL jsonlog를 수집한다. Docker 로그 포맷의
바깥 봉투를 제거한 뒤 애플리케이션 JSON을 파싱하고, 이벤트 시각과 `environment`, `service`, `level`,
`instance`, `deployment_slot`을 Loki에 전달한다. PostgreSQL은 `service=postgresql`로 지정하고
원문 `message`, `user`, `dbname`을 보존한다. SQL 사용자/원문·요청 ID를 인덱스 라벨로 만들지 않는다.
슬로쿼리 패널은 PostgreSQL 로그에 기록된 실행 시간 메시지를 조회하며, 실제 임계값은 DB 설정을 따른다.
운영 로그 경로·수집 권한·회전·삭제 주기는 중앙에서 결정한다.

PostgreSQL 기본 상태는 postgres_exporter → 주 Prometheus, SQL 통계는
pg_stat_statements → PMM client → PMM에서 수집한다. 현재 DB 용량 지표
`pg_custom_database_size_custom_bytes`는 postgres_exporter의 12시간 캐시 쿼리 결과다.
이를 재사용하려면 `monitoring/local/postgres/queries.yml`과 exporter의
`--no-collector.database --extend.query-path=...` 설정을 함께 연결한다.
PMM에서도 DB 용량 중복 조회를 끄고, 검증된 `monitoring/local/pmm/queries-medium.yml`,
`queries-low.yml`, `queries-wal.yml`과 `Configure-PmmCollection.ps1`의 설정 계약을 참고한다.
Windows 초기화 스크립트 자체를 운영 실행 절차에 복사하지 않는다.

PMM 버전·커스텀 쿼리 경로·API는 함께 검증해야 한다. 현재 검증 기준은 PMM 3.7.1이며,
동일 SQL의 계정/DB별 `queryid` 충돌에 관한 QAN 한계는 `LOCAL_MONITORING_ko.md`에 정리되어 있다.
중앙에서 PostgreSQL 확장·최소 권한 계정·로그 설정과 두 Redis exporter를 구성하고 실제 수집을 확인해야 한다.

## 검증과 다음 작업

서버 저장소 검증: 운영/로컬 인증과 health 접근, 운영 JSON 로그, 환경별 파일 생성,
블루·그린 오류율 규칙, 로컬 Grafana 145개 쿼리와 PMM 실제 쿼리.
생성기 테스트는 `python -m unittest discover -s monitoring/tests`로 실행한다.
알림 테스트는 로컬과 운영 예시를 생성한 뒤 아래처럼 실행한다. 경로는 저장소 루트 기준이다.

```sh
python monitoring/render.py --config monitoring/local/render.json --output monitoring/local/runtime/rendered
python monitoring/render.py --config monitoring/production.example.json --output monitoring/local/runtime/production-rendered --components grafana alerts pmm
docker run --rm --mount "type=bind,src=$PWD/monitoring,dst=/monitoring,readonly" --entrypoint /bin/promtool prom/prometheus:v3.14.0 test rules /monitoring/local/prometheus/alerts.test.yml /monitoring/prometheus/production.test.yml
```

이 단계는 운영에 배포한 결과가 아니다. 다음은 중앙 저장소에서 실제 주소·인증·보관/용량·수집 주기·
알림 수신처를 확정하고 구성한 뒤, blue/green 전환·실제 로그·두 Redis·DB·PMM 링크를 확인하는 작업이다.
Python 내부 계측과 메트릭 엔드포인트·로그 출력은 Python 저장소에서 진행한다.
Python 수집 연결의 로컬 설정, 공용 대시보드와 알림 원본은 이 서버 저장소에서 관리하고,
운영의 실제 대상·네트워크·비밀 값·알림 전달은 중앙 배포에서 연결한다.
현재 Spring 화면의 검색엔진 HTTP 호출은 호출자 관점의 지표이며 Python 내부 계측을 대신하지 않는다.
Python 계약에 따른 로컬 수집과 전용 대시보드·현황·로그 필터·알림은 연결되어 있다.
설정·검증·원본 로그 보관 차이는 [검색서버 모니터링 연결](SEARCH_MONITORING_ko.md)을 따른다.
