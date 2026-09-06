# 마켓 데이터 스키마

## 목적
상장 상품 카탈로그, 과거 캔들 수집, 차트 유사도 검색에 필요한 핵심 테이블을 정의한다. 현재 적재 job은 Binance 전용이지만 카탈로그 식별 구조는 provider 중립적이다.

현재 스키마 기준은 순서대로 적용되는 Flyway migration이며, 핵심 파일은 `V2__create_market_data_tables.sql`과 `V14__generalize_market_listing_catalog.sql`이다.

## 공통 시간 정책
- Java entity에서는 시간 값을 `Instant`로 다룬다.
- PostgreSQL에서는 UTC instant 성격의 컬럼을 `timestamptz`로 저장한다.
- Binance 원본 timestamp 값은 감사와 재파싱 검증을 위해 별도 bigint 컬럼에도 보존한다.

적용 대상:

```text
open_time
close_time
created_at
updated_at
discovered_at
downloaded_at
imported_at
```

## market_symbol
안정적인 listing 식별자와 분류 metadata를 저장한다. 기존 FK 보존을 위해 테이블명은 `market_symbol`을 유지한다.

주요 컬럼:

```text
id bigint PK
listing_id varchar(160)
display_name varchar(160)
asset_class varchar(40)
exchange varchar(30)
market_type varchar(30)
symbol varchar(40)
instrument_type varchar(60)
product_form varchar(30)
data_provider varchar(60) nullable
currency varchar(20) nullable
base_asset varchar(30)
quote_asset varchar(30)
status varchar(30)
created_at timestamptz
updated_at timestamptz
```

제약:

```text
unique (listing_id)
unique (exchange, market_type, symbol)
status in ('TRADING', 'BREAK', 'HALT', 'DELISTED', 'UNKNOWN')
```

`exchange`와 `market_type`은 열린 문자열 분류이며 Binance 전용 check constraint는 제거했다. `symbol`은 문자열이므로 한국 종목 코드 `005930` 같은 앞자리 0을 보존한다. 기존 Binance row는 listing ID 형식을 유지하고 `crypto`, 정확한 instrument type, `cash`/`derivative` product form으로 백필한다.

## kline_interval
저장 허용 kline interval 기준 테이블이다.

주요 컬럼:

```text
code varchar(10) PK
duration_minutes integer nullable
enabled boolean
created_at timestamptz
updated_at timestamptz
```

초기 활성 interval:

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w, 1M, 1y
```

`1M`, `1y`의 `duration_minutes`는 null이며 UTC 달력 경계로 계산한다. 고정 길이 interval은 양수 분 단위를 유지한다.

## market_data_file
Binance ZIP 파일 단위 수집 계획과 처리 상태를 저장한다.

`market_data_file`은 exchange/market/symbol 문자열을 반복 저장하지 않고 `market_symbol.id`를 참조한다.

주요 컬럼:

```text
id bigint PK
market_symbol_id bigint FK -> market_symbol(id)
data_type varchar(30)
interval_code varchar(10) FK -> kline_interval(code)
period_type varchar(10)
period_start date
source_url text
checksum varchar(128)
checksum_algorithm varchar(20)
file_size_bytes bigint
status varchar(30)
row_count integer
imported_row_count integer
error_message text
discovered_at timestamptz
downloaded_at timestamptz
imported_at timestamptz
created_at timestamptz
updated_at timestamptz
```

제약:

```text
unique (market_symbol_id, data_type, interval_code, period_type, period_start)
data_type in ('KLINES')
period_type in ('DAILY', 'MONTHLY')
status in ('DISCOVERED', 'DOWNLOADED', 'IMPORTING', 'IMPORTED', 'FAILED', 'SKIPPED')
```

인덱스:

```text
idx_market_data_file_status(status, period_start)
idx_market_data_file_symbol_interval(market_symbol_id, interval_code, period_start)
```

## kline_candle
정규화된 OHLCV candle 데이터를 저장한다.

식별자는 아래 조합이다.

```text
market_symbol_id + interval_code + open_time
```

`kline_candle`에는 별도 bigint surrogate id를 두지 않는다. candle의 자연 식별자만으로 upsert와 조회가 가능하다.

`trade_count`가 null이면 기존 `legacy_trade_count`를 읽는다. 신규 적재·집계는 bigint `trade_count`를 사용한다. `is_complete`는 주·월·년봉의 일봉이 전부 있을 때만 true이며, 형성 중이거나 일봉이 부족한 봉도 조회용으로 저장한다. [집계·보충 정책](../batch/calendar-candle-backfill_ko.md)을 참고한다.

주요 컬럼:

```text
market_symbol_id bigint FK -> market_symbol(id)
interval_code varchar(10) FK -> kline_interval(code)
open_time timestamptz
close_time timestamptz
source_open_time bigint
source_close_time bigint
source_time_unit varchar(20)
open_price numeric(38, 18)
high_price numeric(38, 18)
low_price numeric(38, 18)
close_price numeric(38, 18)
volume numeric(38, 18)
quote_asset_volume numeric(38, 18)
trade_count bigint nullable
legacy_trade_count integer nullable
is_complete boolean not null default true
taker_buy_base_volume numeric(38, 18)
taker_buy_quote_volume numeric(38, 18)
source_file_id bigint FK -> market_data_file(id)
created_at timestamptz
updated_at timestamptz
```

제약:

```text
primary key (market_symbol_id, interval_code, open_time)
source_time_unit in ('MILLISECONDS', 'MICROSECONDS')
```

인덱스:

```text
idx_kline_candle_source_file_id(source_file_id)
```

심볼·interval·시간 조회는 같은 컬럼 순서의 기본키 인덱스를 사용한다. 이 기본키와 중복됐던
`idx_kline_candle_lookup`은 V20에서 제거한다.

## 파티션 정책
- `kline_candle`은 `open_time` 기준 range partition table이다.
- 파티션 단위는 월별이다.
- 각 월별 파티션에는 해당 월의 모든 market type, symbol, interval 데이터가 함께 저장된다.
- batch job은 candle insert 전에 필요한 월별 파티션을 생성한다.

## 저장 정책
- 정규화된 candle 데이터는 우선 PostgreSQL에 저장한다.
- ZIP blob은 PostgreSQL에 저장하지 않는다.
- ZIP metadata는 `market_data_file`에 저장한다.
- 유사도 검색이 대규모에서 느려지면 이후 feature/vector/search 저장소를 별도로 추가한다.

## 컬럼 메모
- Java에서는 `interval`을 사용하지만 DB 컬럼은 PostgreSQL `interval` 타입 키워드와 충돌하지 않도록 `interval_code`를 사용한다.
- `source_time_unit`은 원본 timestamp가 milliseconds인지 microseconds인지 기록한다.
