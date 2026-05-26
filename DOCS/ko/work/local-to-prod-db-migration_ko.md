# 로컬 DB에서 배포 DB로 시장 데이터 이전 작업

## 목적
로컬 PostgreSQL에 수집한 Binance 과거 캔들 데이터를 배포 DB로 옮기는 절차를 정리한다.

이 문서는 실시간 수집 구현이 아니라, 이미 로컬에 채워진 과거 데이터와 관련 메타데이터를 배포 DB에 재현하는 작업만 다룬다.

## 현재 상태
배포 DB 용량 비용 문제로 로컬 과거 캔들 전체 이전은 보류한다.

이 문서는 나중에 배포 DB 용량을 키우거나 별도 대용량 저장 전략을 정한 뒤 이전 작업을 재개할 때 참고용으로 유지한다.

## 기본 원칙
- 배포 DB 작업 전에는 현재 배포 DB 상태를 먼저 백업한다.
- 가능하면 배포 DB는 비어 있거나 초기화 가능한 상태에서 진행한다.
- 애플리케이션 migration은 Flyway로 먼저 맞춘다.
- 대용량 `kline_candle` 데이터는 dump/restore 또는 `COPY` 방식으로 옮긴다.
- 작업 중에는 API 서버가 배포 DB를 쓰지 않게 하거나, 최소한 쓰기 트래픽이 없는 상태에서 진행한다.
- 검증이 끝나기 전까지 로컬 원본 DB를 삭제하지 않는다.

## 이전 대상 테이블
시장 데이터 이전에 필요한 핵심 테이블은 아래다.

```text
market_symbol
kline_interval
market_data_file
kline_candle
```

`flyway_schema_history`는 직접 복사하지 않는다. 배포 DB에서 Flyway가 직접 생성/관리하게 둔다.

`user_*` 테이블은 사용자 운영 데이터 영역이므로, 과거 캔들 이전 작업에서는 기본적으로 건드리지 않는다.

## 0. 도구 확인
로컬 또는 작업 머신에서 PostgreSQL client 도구가 필요하다.

```powershell
pg_dump --version
pg_restore --version
psql --version
```

없다면 PostgreSQL client tools를 설치하고 PATH에 추가한다.

## 1. 연결 정보 준비
작업 편의를 위해 PowerShell 환경변수로 연결 정보를 잡는다.

```powershell
$env:LOCAL_DB_URL="postgresql://localhost:5432/weasel"
$env:LOCAL_DB_USER="postgres"
$env:LOCAL_DB_PASSWORD="로컬비밀번호"

$env:PROD_DB_URL="postgresql://배포DB호스트:5432/weasel"
$env:PROD_DB_USER="배포DB유저"
$env:PROD_DB_PASSWORD="배포DB비밀번호"
```

`psql`은 `PGPASSWORD`를 읽으므로 명령 실행 직전에 아래처럼 지정해서 사용한다.

```powershell
$env:PGPASSWORD=$env:LOCAL_DB_PASSWORD
psql $env:LOCAL_DB_URL -U $env:LOCAL_DB_USER -c "select current_database(), current_user;"

$env:PGPASSWORD=$env:PROD_DB_PASSWORD
psql $env:PROD_DB_URL -U $env:PROD_DB_USER -c "select current_database(), current_user;"
```

반드시 출력이 의도한 DB인지 확인한다.

## 2. 배포 DB 백업
배포 DB가 비어 있다고 생각하더라도 먼저 백업한다.

```powershell
$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$env:PGPASSWORD=$env:PROD_DB_PASSWORD
pg_dump $env:PROD_DB_URL -U $env:PROD_DB_USER -Fc -f "backup-prod-before-market-data-$timestamp.dump"
```

백업 파일이 실제로 생성됐는지 확인한다.

```powershell
Get-Item "backup-prod-before-market-data-$timestamp.dump"
```

## 3. 배포 DB 스키마 준비
배포 DB에는 먼저 애플리케이션 schema가 만들어져 있어야 한다.

가장 단순한 방법은 배포 DB 연결 정보로 API 또는 batch 애플리케이션을 한 번 실행해서 Flyway migration을 적용하는 것이다.

```powershell
$env:SPRING_PROFILES_ACTIVE="prod"
$env:DB_PROD_URL="jdbc:postgresql://배포DB호스트:5432/weasel"
$env:DB_PROD_USERNAME=$env:PROD_DB_USER
$env:DB_PROD_PASSWORD=$env:PROD_DB_PASSWORD

.\gradlew.bat :weasel-batch:bootRun
```

`binance.ingestion.enabled=false`이고 `--job=...`을 주지 않으면 batch job은 실행되지 않는다. Flyway/JPA validate만 통과시키는 용도로 쓴다.

스키마 확인:

```powershell
$env:PGPASSWORD=$env:PROD_DB_PASSWORD
psql $env:PROD_DB_URL -U $env:PROD_DB_USER -c "\dt"
```

아래 테이블이 보여야 한다.

```text
market_symbol
kline_interval
market_data_file
kline_candle
```

## 4. 배포 DB 기존 시장 데이터 정리
배포 DB에 시장 데이터가 이미 있고 다시 옮길 계획이면 먼저 삭제한다.

주의: 아래 명령은 시장 데이터만 지운다. 사용자 테이블은 건드리지 않는다.

```sql
truncate table
    kline_candle,
    market_data_file,
    market_symbol,
    kline_interval
restart identity cascade;
```

PowerShell 실행:

```powershell
$env:PGPASSWORD=$env:PROD_DB_PASSWORD
psql $env:PROD_DB_URL -U $env:PROD_DB_USER -c "truncate table kline_candle, market_data_file, market_symbol, kline_interval restart identity cascade;"
```

배포 DB를 완전히 새로 만든 상태라면 이 단계는 생략할 수 있다.

## 5. 로컬 시장 데이터 dump 생성
대상 테이블만 custom format으로 dump한다.

```powershell
$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$env:PGPASSWORD=$env:LOCAL_DB_PASSWORD
pg_dump $env:LOCAL_DB_URL `
  -U $env:LOCAL_DB_USER `
  -Fc `
  -f "market-data-$timestamp.dump" `
  -t market_symbol `
  -t kline_interval `
  -t market_data_file `
  -t kline_candle
```

파일 크기를 확인한다.

```powershell
Get-Item "market-data-$timestamp.dump"
```

대용량이면 충분한 디스크 여유가 있어야 한다.

## 6. 배포 DB로 restore
배포 DB에는 이미 테이블 구조가 있으므로 data만 복원한다.

```powershell
$env:PGPASSWORD=$env:PROD_DB_PASSWORD
pg_restore `
  -d $env:PROD_DB_URL `
  -U $env:PROD_DB_USER `
  --data-only `
  --disable-triggers `
  --jobs=4 `
  "market-data-$timestamp.dump"
```

`--jobs=4`는 병렬 복원이다. DB 사양이 낮으면 `--jobs=2` 또는 옵션 제거로 낮춘다.

권한 문제로 `--disable-triggers`가 실패하면 해당 옵션을 제거하고 다시 시도한다.

## 7. 시퀀스 보정
`restart identity` 후 data-only restore를 하면 identity sequence가 실제 max id보다 낮을 수 있다.

아래 SQL로 보정한다.

```sql
select setval(pg_get_serial_sequence('market_symbol', 'id'), coalesce((select max(id) from market_symbol), 1), true);
select setval(pg_get_serial_sequence('market_data_file', 'id'), coalesce((select max(id) from market_data_file), 1), true);
```

PowerShell 실행:

```powershell
$env:PGPASSWORD=$env:PROD_DB_PASSWORD
psql $env:PROD_DB_URL -U $env:PROD_DB_USER -c "select setval(pg_get_serial_sequence('market_symbol', 'id'), coalesce((select max(id) from market_symbol), 1), true);"
psql $env:PROD_DB_URL -U $env:PROD_DB_USER -c "select setval(pg_get_serial_sequence('market_data_file', 'id'), coalesce((select max(id) from market_data_file), 1), true);"
```

## 8. 기본 count 검증
로컬과 배포 DB에서 같은 SQL을 실행해 결과가 같은지 비교한다.

### 테이블 row count
```sql
select 'market_symbol' as table_name, count(*) from market_symbol
union all
select 'kline_interval', count(*) from kline_interval
union all
select 'market_data_file', count(*) from market_data_file
union all
select 'kline_candle', count(*) from kline_candle;
```

### market type / interval별 candle count
```sql
select
    ms.market_type,
    c.interval_code,
    count(*) as candle_count,
    min(c.open_time) as first_open_time,
    max(c.open_time) as last_open_time
from kline_candle c
join market_symbol ms on ms.id = c.market_symbol_id
where ms.exchange = 'BINANCE'
group by ms.market_type, c.interval_code
order by ms.market_type, c.interval_code;
```

### file status count
```sql
select
    ms.market_type,
    f.interval_code,
    f.status,
    count(*) as file_count
from market_data_file f
join market_symbol ms on ms.id = f.market_symbol_id
where ms.exchange = 'BINANCE'
group by ms.market_type, f.interval_code, f.status
order by ms.market_type, f.interval_code, f.status;
```

## 9. 샘플 데이터 검증
대표 심볼 몇 개로 실제 candle 범위를 확인한다.

```sql
select
    ms.market_type,
    ms.symbol,
    c.interval_code,
    min(c.open_time) as first_open_time,
    max(c.open_time) as last_open_time,
    count(*) as candle_count
from kline_candle c
join market_symbol ms on ms.id = c.market_symbol_id
where ms.exchange = 'BINANCE'
  and ms.symbol in ('BTCUSDT', 'ETHUSDT', 'SOLUSDT')
  and c.interval_code in ('5m', '15m', '30m', '1h', '4h', '1d', '3d', '1w')
group by ms.market_type, ms.symbol, c.interval_code
order by ms.market_type, ms.symbol, c.interval_code;
```

## 10. 애플리케이션 조회 검증
배포 API가 배포 DB를 바라보는 상태에서 catalog와 candle API를 확인한다.

```text
GET /api/v1/market/catalog
GET /api/v1/market/candles?listingId=binance-spot-btcusdt&timeframe=1d&startTime=1704067200&endTime=1706745600
GET /api/v1/market/candles?listingId=binance-perp-btcusdt&timeframe=1d&startTime=1704067200&endTime=1706745600
```

응답에 candle이 비어 있지 않은지 확인한다.

## 11. 실패 시 복구
복원 중간에 실패했고 배포 DB를 다시 비워도 되는 상태라면:

```powershell
$env:PGPASSWORD=$env:PROD_DB_PASSWORD
psql $env:PROD_DB_URL -U $env:PROD_DB_USER -c "truncate table kline_candle, market_data_file, market_symbol, kline_interval restart identity cascade;"
```

그 뒤 `pg_restore`부터 다시 실행한다.

배포 DB를 이전 상태로 되돌려야 하면 2단계에서 만든 백업 파일을 restore한다. 이 경우 현재 배포 DB를 덮어쓰는 작업이므로 별도 확인 후 진행한다.

## 권장 작업 순서 요약
```text
1. 배포 DB 접속 확인
2. 배포 DB 백업
3. Flyway schema 적용
4. 배포 DB 시장 데이터 truncate
5. 로컬 시장 데이터 dump 생성
6. 배포 DB data-only restore
7. sequence 보정
8. row count 검증
9. symbol/interval 샘플 검증
10. API 조회 검증
```

## 주의 사항
- `flyway_schema_history`는 복사하지 않는다.
- 사용자 테이블은 이 절차에서 건드리지 않는다.
- `kline_candle`은 파티션 테이블이므로 schema는 Flyway와 partition 생성 정책이 먼저 맞아 있어야 한다.
- dump/restore 중 API 서버가 같은 DB를 조회하면 일시적으로 빈 데이터나 부분 데이터가 보일 수 있다.
- 배포 DB 계정이 `--disable-triggers` 권한을 갖지 않으면 해당 옵션을 제거한다.
