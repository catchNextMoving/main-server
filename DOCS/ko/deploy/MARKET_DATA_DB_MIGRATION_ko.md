# 로컬 시장 데이터 운영 DB 이전 런북

## 목적

이 문서는 개발 PC의 PostgreSQL에 축적된 Binance 시장 데이터를 온프레미스 운영 PostgreSQL로 선별
이전하는 전체 절차를 정의한다. 대상은 심볼 메타데이터, 캔들, fixed-window embedding이며 검색 이력,
사용자, 결제, 커뮤니티 데이터는 이전하지 않는다.

이전 archive는 `data-only`다. 운영 스키마와 Flyway 이력은 운영 배포가 먼저 생성하며, HNSW 인덱스는
대량 데이터 적재가 끝난 뒤 운영 DB에서 다시 생성한다.

이 런북은 `storage/db-migration/market-data-20260827` 산출물을 기준으로 작성했지만, 날짜별 실행
디렉터리를 새로 만들면 이후 이전에도 같은 순서로 적용할 수 있다.

## 이전 범위

### 포함 데이터

- `market_symbol`
- `market_symbol_status_history`
- `market_data_file`
- `kline_candle` 및 데이터 기간에 대응하는 월별 파티션
- 다음 fixed-window feature root와 실제 데이터가 있는 leaf partition
  - `chart_window_feature_fixed_12`
  - `chart_window_feature_fixed_24`
  - `chart_window_feature_fixed_48`
  - `chart_window_feature_fixed_72`
  - `chart_window_feature_fixed_96`
  - `chart_window_feature_fixed_120`
  - `chart_window_feature_fixed_144`

### 제외 데이터

- 검색·채팅 이력
- 사용자·인증·프로필 데이터
- 크레딧·결제 데이터
- 커뮤니티 데이터
- Spring Batch 실행 이력과 운영 제어 데이터
- Flyway 이력과 schema DDL
- 일반 인덱스 및 HNSW 인덱스 자체
- 원본에서 비어 있는 다음 feature root
  - `chart_window_feature`
  - `chart_window_feature_fixed_168`
  - `chart_window_feature_fixed_192`
  - `chart_window_feature_fixed_216`
  - `chart_window_feature_fixed_240`
  - `chart_window_feature_multi_scale`

## 전체 순서

```text
이전 범위·버전·용량 확인
→ 개발 DB 쓰기 중지
→ source inventory와 row count 저장
→ metadata/candle/embedding data-only dump
→ archive TOC와 종료 코드 검증
→ 전체 SHA-256 manifest 생성
→ 운영 쓰기 중지와 사전 백업
→ 운영 DB·파티션·HNSW·공유 메모리 사전 준비
→ rsync 전송과 서버 checksum 검증
→ metadata → candle → embedding 순서로 적재
→ sequence 보정과 ANALYZE
→ HNSW 병렬 재생성
→ row count·FK·인덱스·기능 검증
→ 임시 DB 설정과 컨테이너 파일 정리
→ 원래 활성 상태였던 배치 실행기만 재개
```

## 1. 실행 변수와 보안 원칙

명령 예시는 다음 값을 환경에 맞게 치환한다.

```text
RUN_ID=market-data-YYYYMMDD
LOCAL_RUN_ROOT=<repository>/storage/db-migration/${RUN_ID}
SERVER_USER=<SSH 사용자>
SERVER_HOST=<운영 서버 주소>
SERVER_PORT=<SSH 포트>
SERVER_RUN_ROOT=/home/<사용자>/candle-migration/${RUN_ID}
POSTGRES_CONTAINER=<PostgreSQL 컨테이너 이름>
TARGET_DB=<운영 DB 이름>
TARGET_DB_USER=<운영 DB 사용자>
```

- DB 비밀번호, `.env`, PPK/OpenSSH private key를 archive나 저장소에 넣지 않는다.
- private key는 공백이 없는 별도 SSH 경로에 두고 소유자만 읽을 수 있게 한다.
- 로그에 접속 문자열이나 비밀번호를 출력하지 않는다.
- 운영 파일 삭제는 항상 절대 경로를 확인하고 정확한 대상 하나만 처리한다.
- source archive, 서버 수신본, 운영 사전 백업은 최종 승인 전까지 삭제하지 않는다.

Windows에서 MobaXterm을 사용하는 경우 `.ppk`를 MobaKeyGen으로 불러와 OpenSSH private key로
내보낼 수 있다. rsync는 원격 SSH 탭이 아니라 MobaXterm의 64-bit local bash에서 실행한다.

## 2. source 사전 조사와 쓰기 중지

### 2.1 버전 확인

source와 target에서 다음을 확인하고 inventory에 저장한다.

```sql
select current_database(), current_setting('server_version');
select extversion from pg_extension where extname = 'vector';
select version, description, success
from flyway_schema_history
order by installed_rank desc
limit 5;
```

- PostgreSQL major version은 같게 유지한다.
- target의 pgvector는 source와 같거나 호환되는 버전을 사용한다.
- Flyway는 양쪽 모두 같은 최신 migration까지 성공한 상태여야 한다.
- Flyway 비교가 끝났다면 schema와 migration 이력은 dump하지 않는다.

2026-08-27 실행에서는 source가 PostgreSQL 18.3/pgvector 0.8.3, target이 PostgreSQL
18.6/pgvector 0.8.6이었으며 둘 다 Flyway V33까지 성공한 상태였다.

### 2.2 source 쓰기 중지

캔들 수집, 파생봉 집계, feature 생성 작업을 모두 멈춘다. dump 도중 데이터가 바뀌면 metadata,
candle, embedding을 서로 다른 시점으로 추출할 수 있으므로 쓰기 중지는 첫 dump부터 마지막 dump가
끝날 때까지 유지한다.

다음을 확인한다.

- 실행 중인 Batch Job과 별도 ingestion 프로세스가 없다.
- 개발 API 또는 관리 도구가 시장 데이터 쓰기를 시작하지 않는다.
- 필요하면 `pg_stat_activity`에서 `COPY`, `INSERT`, `UPDATE`, `DELETE`, Batch 관련 쿼리를 확인한다.

### 2.3 inventory 생성

최소한 다음을 실행 디렉터리에 저장한다.

- source PostgreSQL·pgvector·Flyway 버전
- 테이블별 정확한 row count
- `kline_candle` 월 파티션 목록과 파티션별 row count
- feature root/leaf partition별 row count
- 비어 있어 제외한 테이블 목록
- `pg_total_relation_size` 기준 예상 크기
- `kline_interval` 값

2026-08-27 inventory는 `storage/db-migration/market-data-20260827/00-inventory`에 있다.

## 3. data-only dump 생성

덤프는 PostgreSQL directory format, zstd level 3, 병렬 작업 4개를 기본으로 한다. 출력 디렉터리가
이미 있으면 덮어쓰지 말고 새 `RUN_ID`를 만든다.

### 3.1 metadata

FK 순서에 필요한 세 테이블만 하나의 directory archive로 만든다.

```powershell
& 'C:\Program Files\PostgreSQL\18\bin\pg_dump.exe' `
  $databaseUrl `
  -U $databaseUser `
  --format=directory `
  --jobs=4 `
  --compress=zstd:level=3 `
  --data-only `
  --no-owner `
  --no-privileges `
  --verbose `
  "--file=$runRoot\01-metadata\dump" `
  --table=public.market_symbol `
  --table=public.market_symbol_status_history `
  --table=public.market_data_file
```

비밀번호는 명령 인자에 넣지 말고 실행 중에만 `PGPASSWORD` 또는 별도 `PGPASSFILE`로 제공한다.

### 3.2 candle

`storage/db-migration/market-data-20260827/run-candle-dump.ps1`을 실행한다.

```powershell
powershell -ExecutionPolicy Bypass -File `
  .\storage\db-migration\market-data-20260827\run-candle-dump.ps1
```

스크립트는 `kline_candle`과 모든 하위 파티션을 data-only로 dump하고 진행 로그, 시작·종료 시각,
종료 코드를 기록한다. 이후 실행에서는 스크립트의 `$runRoot`를 새 `RUN_ID`로 변경한다.

### 3.3 embedding

`storage/db-migration/market-data-20260827/run-embedding-dump.ps1`을 실행한다.

```powershell
powershell -ExecutionPolicy Bypass -File `
  .\storage\db-migration\market-data-20260827\run-embedding-dump.ps1
```

이 스크립트는 데이터가 있는 fixed 12/24/48/72/96/120/144 root와 하위 파티션만 dump한다.

### 3.4 dump 검증

각 archive에 대해 다음을 확인한다.

```powershell
Get-Content .\storage\db-migration\market-data-20260827\logs\candle-dump.exit-code.txt
Get-Content .\storage\db-migration\market-data-20260827\logs\embedding-dump.exit-code.txt

& 'C:\Program Files\PostgreSQL\18\bin\pg_restore.exe' `
  --list .\storage\db-migration\market-data-20260827\02-candles\dump
```

- 모든 dump 종료 코드가 `0`이어야 한다.
- `pg_restore --list`가 오류 없이 TOC를 출력해야 한다.
- TOC에는 대상 table data만 있고 schema, Flyway, HNSW가 없어야 한다.
- dump 후 source row count를 다시 비교해 쓰기 중지가 유지됐는지 확인한다.

### 3.5 SHA-256 manifest

모든 archive, inventory, SQL, 로그를 포함하는 manifest를 만든다.

```powershell
powershell -ExecutionPolicy Bypass -File `
  .\storage\db-migration\market-data-20260827\build-manifest.ps1
```

`build-manifest.ps1`의 `$runRoot`도 실행 날짜에 맞춰야 한다. 생성된
`checksums.sha256` 자체는 hash 대상에서 제외한다.

## 4. target 사전 준비

### 4.1 운영 쓰기 중지

운영의 모든 시장 데이터 producer를 중지한다. 2026-08-27 중앙 배포에서는 다음 유닛을 확인했다.

```bash
sudo systemctl stop catchnext-batch-queue.timer
sudo systemctl stop catchnext-batch-queue.service
sudo systemctl stop catchnext-batch-daily.timer
sudo systemctl stop catchnext-batch-daily.service

systemctl is-active catchnext-batch-queue.timer
systemctl is-active catchnext-batch-queue.service
systemctl is-active catchnext-batch-daily.timer
systemctl is-active catchnext-batch-daily.service
```

모두 `inactive`인지 확인한다. 중지 전 각 timer의 `is-enabled` 상태를 기록해 마지막에 원래 활성
상태만 복구한다. API를 통해 신규 수동 요청이 생성될 수 있다면 유지보수 중에는 해당 진입점도 막는다.

### 4.2 target preflight

다음을 확인한다.

- PostgreSQL container가 정상이고 target DB에 연결된다.
- PostgreSQL/pgvector/Flyway 버전이 사전 조건을 만족한다.
- 대상 데이터 테이블이 비어 있다.
- `kline_interval`에 Flyway가 만든 interval 12개가 있다.
- 예상 최종 DB와 임시 archive를 모두 수용할 디스크가 있다.
- 실행 중인 다른 restore, index build, vacuum이 없다.

비어 있는 target이라도 rollback 지점을 남기기 위해 전체 custom-format 백업을 만든다.

```bash
mkdir -p "$SERVER_RUN_ROOT/server-pre-restore-backup"

docker exec "$POSTGRES_CONTAINER" \
  pg_dump -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  --format=custom --no-owner --no-privileges \
  > "$SERVER_RUN_ROOT/server-pre-restore-backup/weasel-before-market-data-load.dump"

docker exec -i "$POSTGRES_CONTAINER" pg_restore --list \
  < "$SERVER_RUN_ROOT/server-pre-restore-backup/weasel-before-market-data-load.dump" \
  > /dev/null
```

### 4.3 candle 월 파티션 생성

Flyway가 만든 `kline_candle` parent 아래에 source와 동일한 월 파티션을 생성한다.

```bash
docker exec -i "$POSTGRES_CONTAINER" \
  psql -v ON_ERROR_STOP=1 -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  < "$SERVER_RUN_ROOT/00-inventory/prepare-target-candle-partitions.sql"
```

2026-08-27 산출물은 2017-01부터 2026-08까지 116개 파티션을 생성한다. 이후 실행에서는 source
inventory를 기준으로 파일을 다시 생성해야 한다.

## 5. HNSW 사전 계획과 Docker 공유 메모리

이 단계는 대량 embedding 적재 전에 반드시 끝낸다. HNSW가 붙은 상태로 embedding을 적재하지 않으며,
재생성 작업을 64MB Docker 공유 메모리와 단일 worker로 시작하지 않는다.

### 5.1 현재 자원 확인

```bash
docker inspect "$POSTGRES_CONTAINER" \
  --format 'cpu={{.HostConfig.NanoCpus}} memory={{.HostConfig.Memory}} shm={{.HostConfig.ShmSize}}'

docker exec "$POSTGRES_CONTAINER" psql -U "$TARGET_DB_USER" -d "$TARGET_DB" -Atc \
  "select name, setting from pg_settings where name in
   ('maintenance_work_mem','max_worker_processes','max_parallel_workers',
    'max_parallel_maintenance_workers') order by name"
```

pgvector 병렬 HNSW 생성에서는 Docker `shm_size`가 HNSW 세션의 `maintenance_work_mem` 이상이어야
한다. 24코어·60GiB RAM 장비에서 한 번에 HNSW 하나를 최대 8프로세스로 만드는 시작값은 다음과 같다.

```yaml
services:
  postgres:
    shm_size: 16gb
```

```sql
set maintenance_work_mem = '8GB';
set max_parallel_maintenance_workers = 7;
```

`shm_size` 변경은 container 재생성이 필요하다. DB volume 연결과 사전 백업을 확인한 뒤 운영 쓰기가
중지된 유지보수 시간에 적용한다. 변경 후 `docker inspect` 결과가 의도한 byte 수인지 확인한다.
`max_worker_processes`와 `max_parallel_workers`가 필요한 worker 수 이상인지도 확인하며, 이 두 값을
높이면 PostgreSQL 재시작이 필요할 수 있다.

서버 사양이 다르면 값을 그대로 복사하지 않는다. 먼저 가장 큰 leaf partition 하나를 만들어 소요 시간,
CPU, RAM, `/dev/shm`, 디스크 I/O를 측정한다. 안정적이면 나머지 인덱스를 같은 설정으로 순차 생성한다.
독립 인덱스 여러 개를 동시에 만들려면 각 세션의 합산 메모리와 worker 수가 서버 한도를 넘지 않는지
별도로 계산한다.

### 5.2 HNSW DDL 보존과 제거

Flyway가 빈 target에 미리 생성한 HNSW 가운데 실제 데이터를 적재할 fixed 12~144 leaf 인덱스만
대상으로 한다. 빈 fixed 168~240과 multi-scale 인덱스는 유지한다.

제거 전에 `pg_get_indexdef`로 재생성 SQL을 저장하고 hash를 남긴다.

```sql
\pset tuples_only on
\o recreate-loaded-hnsw.sql

select pg_get_indexdef(i.indexrelid) || ';'
from pg_index i
join pg_class idx on idx.oid = i.indexrelid
join pg_class tbl on tbl.oid = i.indrelid
join pg_am am on am.oid = idx.relam
where am.amname = 'hnsw'
  and tbl.relname ~ '^chart_window_feature_fixed_(12|24|48|72|96|120|144)_(5m|15m|30m|1h|4h|1d|3d|1w)$'
order by tbl.relname, idx.relname;

\o
```

예상 DDL 수를 source inventory와 비교한다. 2026-08-27 실행에서는 56개였다. 동일 조건으로 drop
SQL도 생성한다.

```sql
\pset tuples_only on
\o drop-loaded-hnsw.sql

select format('drop index if exists %I.%I;', ns.nspname, idx.relname)
from pg_index i
join pg_class idx on idx.oid = i.indexrelid
join pg_namespace ns on ns.oid = idx.relnamespace
join pg_class tbl on tbl.oid = i.indrelid
join pg_am am on am.oid = idx.relam
where am.amname = 'hnsw'
  and tbl.relname ~ '^chart_window_feature_fixed_(12|24|48|72|96|120|144)_(5m|15m|30m|1h|4h|1d|3d|1w)$'
order by tbl.relname, idx.relname;

\o
```

두 SQL의 line count와 SHA-256을 확인한 다음 drop SQL을 실행한다. 대상 56개만 제거하고, 제거 후
동일 regex로 조회한 target HNSW 수가 0인지 확인한다. 전체 HNSW 수는 빈 테이블용 인덱스가 남아
있으므로 0이 아닐 수 있다.

## 6. bulk restore용 임시 PostgreSQL 설정

원래 값을 먼저 기록한다.

```sql
select name, setting, unit, source
from pg_settings
where name in (
  'max_wal_size',
  'checkpoint_timeout',
  'checkpoint_completion_target',
  'wal_compression',
  'maintenance_work_mem'
)
order by name;
```

디스크 여유와 crash recovery 정책을 확인한 뒤 bulk restore 기간에만 다음 값을 적용할 수 있다.

```sql
alter system set max_wal_size = '16GB';
alter system set checkpoint_timeout = '15min';
alter system set checkpoint_completion_target = '0.9';
alter system set wal_compression = 'zstd';
select pg_reload_conf();
```

- `max_wal_size`와 `checkpoint_timeout`은 대량 쓰기 중 checkpoint 빈도를 줄인다.
- `maintenance_work_mem`은 일반 데이터 적재 속도용 전역값이 아니다. HNSW 생성 psql 세션에서만 높인다.
- 값이 적용됐는지 `pg_settings`로 다시 확인한다.
- 이전이 끝나면 반드시 `ALTER SYSTEM RESET`으로 원복한다.

## 7. rsync 전송과 checksum 검증

MobaXterm local bash 예시다. SSH key는 가능하면 공백이 없는 `$HOME/.ssh` 아래에 둔다.

```bash
RUN_ID=market-data-YYYYMMDD
LOCAL_RUN_ROOT=/drives/c/project/catchnextmoving/backend/weasel/storage/db-migration/$RUN_ID
SSH_KEY=$HOME/.ssh/catchnext-server
SERVER_USER=<SSH 사용자>
SERVER_HOST=<운영 서버 주소>
SERVER_PORT=<SSH 포트>
SERVER_RUN_ROOT=/home/$SERVER_USER/candle-migration/$RUN_ID

ssh -i "$SSH_KEY" -p "$SERVER_PORT" "$SERVER_USER@$SERVER_HOST" \
  "mkdir -p '$SERVER_RUN_ROOT'"

rsync -avh --partial --info=progress2 \
  -e "ssh -i $SSH_KEY -p $SERVER_PORT" \
  "$LOCAL_RUN_ROOT/" \
  "$SERVER_USER@$SERVER_HOST:$SERVER_RUN_ROOT/"
```

전송이 끊기면 같은 명령을 다시 실행한다. rsync는 완료된 파일을 재전송하지 않고 이어서 처리한다.

서버에서 manifest를 검증한다.

```bash
cd "$SERVER_RUN_ROOT"
sha256sum -c checksums.sha256
```

하나라도 실패하면 restore를 시작하지 않는다. 2026-08-27 실행에서는 215개 regular file,
40.24GB를 전송했고 전체 checksum이 일치했다.

## 8. archive를 PostgreSQL container로 복사

호스트 수신 디렉터리가 container에 mount되지 않았다면 restore용 임시 경로로 복사한다.

```bash
CONTAINER_TMP=/tmp/$RUN_ID

docker exec "$POSTGRES_CONTAINER" mkdir -p \
  "$CONTAINER_TMP/metadata" \
  "$CONTAINER_TMP/candles" \
  "$CONTAINER_TMP/embeddings"

docker cp "$SERVER_RUN_ROOT/01-metadata/dump/." \
  "$POSTGRES_CONTAINER:$CONTAINER_TMP/metadata/"
docker cp "$SERVER_RUN_ROOT/02-candles/dump/." \
  "$POSTGRES_CONTAINER:$CONTAINER_TMP/candles/"
docker cp "$SERVER_RUN_ROOT/03-embeddings/dump/." \
  "$POSTGRES_CONTAINER:$CONTAINER_TMP/embeddings/"
```

복사 후 container 내부 archive 크기와 `toc.dat` 존재를 확인한다. 이 복사본은 최종 검증 뒤 삭제한다.

## 9. 데이터 적재

모든 `pg_restore`에서 종료 코드와 stdout/stderr 로그를 별도로 보존한다. 오류가 발생하면 다음 단계로
진행하지 않는다.

### 9.1 metadata

FK 순서를 지켜 한 테이블씩 적재한다.

```bash
docker exec "$POSTGRES_CONTAINER" pg_restore \
  -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  --data-only --no-owner --no-privileges \
  --table=public.market_symbol \
  "$CONTAINER_TMP/metadata"

docker exec "$POSTGRES_CONTAINER" pg_restore \
  -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  --data-only --no-owner --no-privileges \
  --table=public.market_symbol_status_history \
  "$CONTAINER_TMP/metadata"

docker exec "$POSTGRES_CONTAINER" pg_restore \
  -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  --data-only --no-owner --no-privileges \
  --table=public.market_data_file \
  "$CONTAINER_TMP/metadata"
```

### 9.2 candle

```bash
docker exec "$POSTGRES_CONTAINER" pg_restore \
  -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  --data-only --no-owner --no-privileges --jobs=4 \
  "$CONTAINER_TMP/candles"
```

메모리나 디스크 I/O가 포화되면 `--jobs=2`로 낮춘다.

### 9.3 embedding

```bash
docker exec "$POSTGRES_CONTAINER" pg_restore \
  -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  --data-only --no-owner --no-privileges --jobs=4 \
  "$CONTAINER_TMP/embeddings"
```

이 시점에는 적재 대상 HNSW가 없어야 한다. HNSW가 남아 있으면 행마다 인덱스를 갱신하므로 bulk load가
크게 느려질 수 있다.

## 10. 후처리와 데이터 검증

sequence를 보정하고 통계를 갱신한다.

```bash
docker exec -i "$POSTGRES_CONTAINER" \
  psql -v ON_ERROR_STOP=1 -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  < "$SERVER_RUN_ROOT/post-restore.sql"
```

그다음 정확한 row count, FK orphan, invalid index를 검증한다.

```bash
docker exec -i "$POSTGRES_CONTAINER" \
  psql -v ON_ERROR_STOP=1 -U "$TARGET_DB_USER" -d "$TARGET_DB" \
  < "$SERVER_RUN_ROOT/verify-target.sql"
```

- 모든 row count가 source CSV와 정확히 같아야 한다.
- `missing_symbol_references`와 `missing_source_file_references`가 모두 0이어야 한다.
- invalid/unready index 조회 결과가 없어야 한다.

## 11. HNSW 병렬 재생성

HNSW 실행 SQL의 첫 부분에 세션 설정과 오류 즉시 중단을 넣는다.

```sql
\set ON_ERROR_STOP on
\timing on
set maintenance_work_mem = '8GB';
set max_parallel_maintenance_workers = 7;
```

먼저 가장 큰 leaf partition 하나를 생성해 실제 worker 사용량, 메모리, shared memory와 소요 시간을
검증한다. 문제가 없으면 저장해 둔 나머지 `create index ... using hnsw` DDL을 실행한다.

노트북·MobaXterm·Codex 대화 연결이 끊겨도 작업이 종료되지 않도록 서버의 `tmux`, `screen`, 별도
systemd oneshot 또는 검증된 `nohup` runner에서 실행한다. 실행 SQL, 시작·종료 시각, PID/유닛 이름,
stdout/stderr 로그와 SQL hash를 `server-db-control` 및 `server-load-logs`에 남긴다.

진행률은 별도 연결에서 확인한다.

```sql
select relid::regclass, phase, tuples_done
from pg_stat_progress_create_index;
```

완료 후 대상과 전체 HNSW를 모두 검사한다.

```sql
select
    count(*) as hnsw_count,
    count(*) filter (where i.indisvalid and i.indisready) as valid_ready_count
from pg_index i
join pg_class idx on idx.oid = i.indexrelid
join pg_am am on am.oid = idx.relam
where am.amname = 'hnsw';
```

2026-08-27 실행의 기대값은 적재 대상 56/56, 전체 93/93 valid/ready였다.

## 12. 임시 설정 원복과 정리

bulk restore를 위해 바꾼 항목만 원복한다.

```sql
alter system reset max_wal_size;
alter system reset checkpoint_timeout;
alter system reset checkpoint_completion_target;
alter system reset wal_compression;
select pg_reload_conf();
```

`pg_settings`에서 원래 값을 확인한다. 2026-08-27 target의 원래값은 `max_wal_size=1GB`,
`checkpoint_timeout=5min`, `checkpoint_completion_target=0.9`, `wal_compression=off`,
`maintenance_work_mem=64MB`였다.

container 임시 archive는 경로를 검증한 뒤에만 삭제한다.

```bash
resolved_tmp=$(docker exec "$POSTGRES_CONTAINER" readlink -f "$CONTAINER_TMP")
test "$resolved_tmp" = "$CONTAINER_TMP"
docker exec "$POSTGRES_CONTAINER" test -d "$CONTAINER_TMP"
docker exec "$POSTGRES_CONTAINER" rm -rf -- "$CONTAINER_TMP"
docker exec "$POSTGRES_CONTAINER" test ! -e "$CONTAINER_TMP"
```

호스트의 서버 수신본과 운영 사전 백업은 최종 승인과 보존 정책 확정 전까지 유지한다.

## 13. 최종 검증과 쓰기 재개

최종 로그에 다음을 남기고 SHA-256을 생성한다.

- PostgreSQL·pgvector·Flyway 버전
- source와 target의 테이블별 row count
- FK orphan 0건
- 대상 HNSW 수와 valid/ready 수
- 전체 invalid/unready index 0건
- 실행 중인 `CREATE INDEX` 0건
- DB·HNSW 크기와 디스크 여유
- 임시 PostgreSQL 설정 원복값
- 중지한 서비스·timer의 현재 상태

DB 검증 후 candle 조회와 vector 유사도 검색 smoke test를 수행한다. 마지막으로 중지 전
`enabled/active`였던 producer만 재개한다.

2026-08-27 중앙 배포에서는 manual batch queue timer만 원래 enabled였고 daily timer는 disabled였다.

```bash
sudo systemctl start catchnext-batch-queue.timer

systemctl is-active catchnext-batch-queue.timer
systemctl is-enabled catchnext-batch-queue.timer
systemctl show catchnext-batch-queue.service \
  -p ActiveState -p SubState -p Result -p ExecMainStatus --no-pager
systemctl list-timers catchnext-batch-queue.timer --all --no-pager
```

`catchnext-batch-queue.service`는 oneshot이므로 평소 `inactive/dead`여도 직전 `Result=success`,
`ExecMainStatus=0`이면 정상이다. 원래 disabled였던 `catchnext-batch-daily.timer`는 별도 운영 정책 확정
없이 활성화하지 않는다.

## 14. 실패 시 중단 기준

다음 중 하나라도 발생하면 쓰기를 재개하지 않는다.

- rsync checksum 불일치
- `pg_restore` 종료 코드가 0이 아님
- source/target row count 불일치
- FK orphan 존재
- invalid/unready index 존재
- 예상 HNSW 수 불일치
- 디스크 여유 부족 또는 PostgreSQL OOM/shared memory 오류

부분 적재 상태를 임의로 삭제하거나 운영 DB를 초기화하지 않는다. 실패 로그와 마지막 성공 단계를 보존한
뒤, 재실행 가능한 archive인지 판단한다. target을 되돌려야 한다면 사전 백업의 TOC와 checksum을 먼저
확인하고 별도의 승인된 복구 절차로 수행한다.

## 15. 2026-08-27 실행 결과

- 전송: regular file 215개, 40.24GB, SHA-256 전체 일치
- `market_symbol`: 1,388행
- `market_symbol_status_history`: 1,420행
- `market_data_file`: 195,069행
- `kline_candle`: 504,935,251행
- fixed-window embedding: 29,611,679행
- candle 월 파티션: 116개 생성
- symbol/source file FK orphan: 0건
- 적재 대상 HNSW: 56/56 valid/ready
- 전체 HNSW: 93/93 valid/ready
- 전체 invalid/unready index: 0건
- 최종 DB 크기: 약 200GB
- HNSW 합계: 약 37GB
- container 임시 archive 38GB 정리 후 서버 디스크 여유: 약 591GB
- 운영 사전 백업과 서버 수신 archive 보존
- manual batch queue timer 정상 재개, automatic daily timer는 disabled 유지

### 실행 회고

당시 PostgreSQL container의 `/dev/shm`은 64MB였다. HNSW 세션에서
`maintenance_work_mem=8GB`를 사용하면서 shared memory 오류를 피하려고
`max_parallel_maintenance_workers=0`으로 실행했고, HNSW 56개 재생성에 약 2시간 7분이 걸렸다.

후속 이전에서는 이 선택을 반복하지 않는다. HNSW 시작 전에 `shm_size`를 충분히 확보하고 대표
인덱스로 병렬 빌드를 검증한 뒤 진행한다. 운영 설정 변경이나 container 재생성이 필요하면 작업을 다음
세션으로 넘기더라도 먼저 사용자에게 예상 단축 효과, 재시작 범위, 위험과 대안을 제시한다.

## 16. 참고 자료

- PostgreSQL 18 `pg_dump`: <https://www.postgresql.org/docs/18/app-pgdump.html>
- PostgreSQL 18 `pg_restore`: <https://www.postgresql.org/docs/18/app-pgrestore.html>
- PostgreSQL 18 `CREATE INDEX` 병렬 빌드: <https://www.postgresql.org/docs/18/sql-createindex.html>
- PostgreSQL 18 resource 설정: <https://www.postgresql.org/docs/18/runtime-config-resource.html>
- PostgreSQL 18 WAL과 checkpoint 설정: <https://www.postgresql.org/docs/18/runtime-config-wal.html>
- pgvector HNSW build와 Docker shared memory: <https://github.com/pgvector/pgvector#hnsw>
