# 검색 V2 스키마와 운영 준비

이 문서는 배포 준비 계약이며 운영 적용·활성화가 끝났다는 증거가 아니다. 엔진 접수와 체크포인트는 [검색엔진 플랫폼](search-engine-platform_ko.md)을 따른다. 별도 트래픽 전환 단계까지 기본 엔진은 V1으로 유지한다.

## 책임과 지원 범위

Flyway V52는 빈 가격 추출 함수, `chart_window_price_feature_v2_{12,24,48,72,96,120,144}` 부모 7개, interval leaf 56개와 `price-v1` 준비 상태를 생성한다. 현재 Python 엔진이 지원하는 길이와 일치한다. interval은 `5m,15m,30m,1h,4h,1d,3d,1w`이며 기존 짧은 interval의 데이터 범위 제한은 유지한다. V1의 168~240 길이는 V2 테이블 없이 기존 fixed 피처에 계속 저장한다.

V52는 과거 피처 복사, HNSW 생성, 트래픽 활성화를 수행하지 않는다. 호환되는 기존 실험 테이블·데이터·체크포인트는 보존하고 미지원 길이의 기존 12개 상태만 테이블 삭제 없이 RETIRED로 바꾼다. 기존 SQL은 `operations/search_v2/fixtures`의 테스트 자료로만 보관하며 배포용 migration과 예전 Spring 실행기는 포함하지 않는다. 이미 적용된 migration을 수정하거나 V2 승격을 위해 Flyway 이력을 repair하지 않는다. 호환되지 않는 기존 사이드카·파티션은 교체하지 않고 migration을 실패시킨다.

일반 배치는 같은 트랜잭션에서 fixed와 지원 길이의 V2 피처를 갱신한다. 운영 복사와 잠금 순서를 맞추기 위해 fixed 행을 먼저 잠그고 삭제한 뒤 사이드카를 처리한다. 새 writer보다 V52를 먼저 적용하고, 온라인 백필보다 새 writer를 먼저 배포한다. V2는 가격·4채널 후보를 함께 조회하므로 기존 fixed HNSW도 유지한다.

## 계정과 실행 경계

스키마는 Flyway 역할이 생성한다. 과거 데이터 DML과 동시 인덱스 생성은 의도한 운영 DB에 별도로 접속한 운영 프로세스가 수행한다. 검색 읽기 계정은 계속 읽기 전용으로 둔다. V52와 운영 도구에는 계정명·주소·비밀번호·권한 부여문을 하드코딩하지 않는다.

| 역할·작업 | 필요한 권한 |
| --- | --- |
| Migration | 기존 Flyway DDL 권한과 테이블·함수 생성에 맞는 소유권 |
| 일반 배치 | 지원 사이드카 부모의 SELECT/INSERT/UPDATE/DELETE, 원본 접근과 함수 EXECUTE |
| 백필 운영 계정 | 원본 SELECT와 행 잠금에 필요한 권한, 대상 INSERT/UPDATE, 준비 상태 SELECT/UPDATE, 함수 EXECUTE, schema USAGE |
| 인덱스 운영 계정 | 대상 leaf 소유권 또는 사용 가능한 소유자 역할 멤버십, 관련 schema 권한과 ANALYZE/MAINTAIN 권한 |
| 활성화 운영 계정 | 엔진 registry와 준비 상태의 SELECT/UPDATE, 인덱스 catalog 조회 |
| 검색 읽기 계정 | schema USAGE, 새 사이드카 부모와 기존 fixed·catalog·candle의 SELECT |

서버 OS/SSH 로그인 계정과 DB 역할은 별개다. 일반 DML 권한만으로 인덱스 소유권을 얻지는 않는다. migration 뒤 기존 grant/default privileges를 확인하며 읽기 계정을 쓰기 계정으로 바꾸거나 애플리케이션 권한을 묵시적으로 확대하지 않는다. 소유권과 동시 생성 조건은 PostgreSQL [CREATE INDEX](https://www.postgresql.org/docs/18/sql-createindex.html)를 따른다.

## 도구 설치와 접속 정보

검토한 릴리스의 `operations/search_v2/manage.py`와 같은 폴더의 고정 `requirements.txt`를 사용한다. 온프레미스의 운영 도구 환경 또는 승인된 일회성 컨테이너에서 실행한다. 실제 네트워크·비밀 파일 mount·기동 방식은 온프레미스의 기존 운영 수단을 따른다. 운영에서 `bootRun`이나 local 기본 프로필을 사용하지 않는다. 도구는 일반 Spring 기동과 분리되며 Flyway를 실행하지 않는다. 명시적 `activate --all --execute`는 전체 단위와 인덱스 검증 완료를 확인한 뒤 V2 활성화와 기본값 설정을 한 트랜잭션으로 수행한다.

libpq의 `PGHOST`, `PGPORT`, `PGUSER`, `PGDATABASE`와 보호된 `PGPASSFILE` 사용을 권장한다. 비밀번호를 인자·셸 이력·보고서·환경파일 원문으로 노출하지 않는다. `--database`로 검토한 DB 이름을 명시한다. `--schema` 기본값은 `public`이며 migration 대상 schema와 같아야 한다.

```bash
python operations/search_v2/manage.py preflight --database "$PGDATABASE"
python operations/search_v2/manage.py status --database "$PGDATABASE"
```

두 명령은 읽기 전용이다. 버전·테이블 소유자·권한·추정 행 수·관계 크기만 출력하며 전체 count를 수행하지 않는다. 여유 디스크, WAL·복제 여유, 실행 중인 작업과 잠금, catalog 정규화, 실제 이미지 digest는 별도로 확인한다. Python readiness는 DB·Redis 연결만 확인하며 V2 준비 완료를 보장하지 않는다.

## 준비 순서

이번 배포는 실사용자가 없고 서비스 중단을 허용하는 전제다. 새 V2 접수 차단 장치, 무중단 전환, 기존 사용자 요청 drain은 필요하지 않다. 필요하면 API·검색 서비스를 중지하고 DB 작업 중 예약 배치를 잠시 멈춘다. 기존 배포 스크립트의 소켓 확인은 기동 순서로 맞출 실행 전제일 뿐 새 차단 장치를 만들 이유가 아니다.

1. V52 자동 배포를 시작하는 main 릴리스 PR을 머지하기 전에 예약 배치를 멈추고 겹치는 피처 작업이 있으면 끝내거나 중지한다. API·검색 서비스도 필요하면 중지한다. 사용자 요청 유지나 무중단은 요구하지 않으며 대상 DB·디스크·운영 권한을 확인한다.
2. 기존 Flyway 흐름으로 V52를 적용하고 새 API·배치·검색 코드를 배포한다. 56개 상태와 읽기·배치 권한을 확인한다. 복사·인덱스 작업 동안 예약 배치는 중지해 두며 이번 배포에서 writer를 동시에 실행할 필요는 없다.
3. 대표 leaf 하나부터 준비한다. 아래는 12/1h 예시이며 실제 대표 대상과 처리량은 운영 담당자가 정한다.

```bash
python operations/search_v2/manage.py backfill --database "$PGDATABASE" --window-size 12 --interval 1h --execute --batch-size 1000 --max-batches 20
python operations/search_v2/manage.py index --database "$PGDATABASE" --window-size 12 --interval 1h --execute --statement-timeout-seconds 3600
python operations/search_v2/manage.py validate --database "$PGDATABASE" --window-size 12 --interval 1h --execute --statement-timeout-seconds 600
```

백필은 작업 예산이 남아 종료하면 75를 반환한다. 같은 명령을 재실행하여 COPIED/종료 코드 0까지 진행하고, 부분 복사 상태에서 index를 실행하지 않는다. 대표 대상 측정 후 두 대상 인자 대신 `--all`을 주면 전체 56개를 순차 처리한다. 장시간 명령은 온프레미스의 기존 지속 실행 수단을 사용하고 로그·종료 코드를 보관한다. 운영 처리 속도를 가정해 한도를 정하지 않는다.

상태는 `PENDING -> COPYING -> COPIED -> INDEXING -> VALIDATING -> READY`다. 변경 명령은 `--execute`, 명시적 대상과 DB 공통 advisory lock이 필요하다. 시장 심볼·시작 시간·피처 버전 체크포인트를 각 제한된 복사 트랜잭션과 함께 확정한다. 원본 행을 잠그며 더 최신인 사이드카 원본 타임스탬프를 덮지 않는다. deadlock·timeout이면 경합을 해결한 뒤 확정된 위치부터 재실행한다. 누적 복사 건수는 현재 데이터 건수 검증을 대신하지 않는다.

index는 트랜잭션 블록 밖의 autocommit에서 leaf별 `CREATE INDEX CONCURRENTLY`를 실행하고 leaf·부모 통계를 갱신한다. 기존 이름의 인덱스도 대상 테이블·방식·벡터 컬럼·L2 연산자 클래스를 검사한다. validate는 일관된 스냅샷에서 행 수·누락/초과 키·벡터·메타데이터·원본 타임스탬프를 검사한다. 인덱스와 데이터가 모두 유효해야 READY가 된다. 검증도 큰 조회가 될 수 있으므로 실행 시간대와 statement timeout을 정한다.

4. 모두 READY인지 확인하고 대표 V2 조회를 검증한 뒤 V2를 지원하는 Python·API 이미지가 배포됐는지 확인하고 아래 명시적 활성화 명령을 실행한다. 서비스를 기동하고 회원·비회원 검색을 확인한 다음 예약 배치를 재개한다. 명시적 activate만 기본 엔진과 ACTIVE 상태를 변경하며 migration·backfill·index·validate는 변경하지 않는다.

```bash
python operations/search_v2/manage.py activate --database "$PGDATABASE" --all --execute
```

## 실패와 복구

- 종료 코드 1은 실패다. 비밀값과 DB 원문 오류 대신 제한된 코드·SQLSTATE를 출력하고 마지막 확정 위치를 유지한다. 75는 복사 예산 종료이므로 상태를 확인하고 재개한다.
- 무효 HNSW를 자동 삭제하지 않는다. 검토 후 `index --repair-invalid-index`를 명시해야 운영 계정 소유의 무효 인덱스를 재생성한다. 다른 정의의 같은 이름은 이 옵션으로도 거부하고 정상 인덱스는 복구 명목으로 삭제하지 않는다.
- 누락·오래된 데이터가 검출되면 V2 활성화를 멈추고 writer·원본을 확인한 뒤 `backfill --restart`로 처음부터 재처리한다. 대상 데이터는 비우지 않는다. 초과 행 정리는 별도 검토가 필요하며 자동 삭제하지 않는다.
- ACTIVE 단위를 다시 만들 때는 서비스·작업을 중지하고 운영자가 준비 상태를 되돌린 뒤 복사한다. API는 준비되지 않은 기본 엔진을 거부하며, 이 작업 중 V1을 사용자에게 계속 제공할 필요는 없다.
- 이미지 복구는 직전 정상 digest를 사용하고 additive 테이블·migration 이력은 남긴다. 코드 복구를 위해 V2 데이터나 릴리스 태그를 삭제·변경하지 않는다.

## 기본값과 검증

V2의 누락 가중치는 Python이 가격/몸통/꼬리/거래량/변동성 `.50/.07/.07/.30/.06`으로 채우며 V1은 `.30/.30/.20/.15/.05`를 유지한다. 회원·비회원에 같은 규칙을 적용하고 명시한 부분 필드·0은 보존한다. Spring은 엔진의 effective options와 hash를 그대로 저장·재사용한다.

기존 격리 인프라 계약으로 Java small/medium 테스트를 실행한다. 운영 도구는 pgvector가 있는 일회성 `TEST_DB_URL`과 테스트 계정으로 `python -m pytest operations/search_v2/test_manage.py -q`를 실행한다. 테스트는 독립 schema·역할을 만들고 제거하므로 개발·운영 DB를 대상으로 지정하지 않는다.
