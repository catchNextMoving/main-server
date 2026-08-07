# Kline Candle

## 목적
`kline_candle`은 과거 차트 유사도 검색에 사용할 정규화된 OHLCV 데이터를 저장한다.

## 식별자
candle은 아래 조합으로 식별한다.

```text
market_symbol_id + interval_code + open_time
```

`market_symbol_id`는 `listing_id`, symbol/display name, 분류, 거래소, provider metadata를 가진 일반화된 `market_symbol` listing 카탈로그를 참조한다.

`kline_candle`에는 별도 bigint surrogate id를 두지 않는다.

## 주요 컬럼
```text
market_symbol_id
interval_code
open_time
close_time
source_open_time
source_close_time
source_time_unit
open_price
high_price
low_price
close_price
volume
quote_asset_volume
trade_count
taker_buy_base_volume
taker_buy_quote_volume
source_file_id
created_at
updated_at
```

`source_file_id`는 해당 candle을 적재한 `market_data_file`을 참조한다.

## Binance CSV 매핑
Binance kline CSV 필드는 아래 컬럼으로 매핑한다.

- `open_time`
- `open_price`
- `high_price`
- `low_price`
- `close_price`
- `volume`
- `close_time`
- `quote_asset_volume`
- `trade_count`
- `taker_buy_base_volume`
- `taker_buy_quote_volume`

Binance가 unused로 표시한 필드는 사용하지 않는다.

## 시간 정책
- Java에서는 `Instant`로 다룬다.
- DB에서는 `open_time`, `close_time`, `created_at`, `updated_at`을 `timestamptz`로 저장한다.
- `open_time`을 candle 시작 시각의 기준값으로 사용한다.
- `close_time`은 원본 metadata와 검증 보조값으로 사용한다.
- Binance 원본 데이터가 millisecond 또는 microsecond일 수 있으므로 `source_open_time`, `source_close_time`, `source_time_unit`을 보존한다.

## 가격/수량 정밀도
가격과 수량 계열 컬럼은 PostgreSQL `numeric(38, 18)`로 저장한다.

대상:

```text
open_price
high_price
low_price
close_price
volume
quote_asset_volume
taker_buy_base_volume
taker_buy_quote_volume
```

## 파티션 정책
- candle은 `open_time` 기준 월별 range partition에 저장한다.
- 각 월별 파티션에는 해당 월의 모든 market type, symbol, interval이 함께 저장된다.
- batch job은 insert/upsert 전에 필요한 월별 파티션을 생성한다.

## Upsert 정책
`market_symbol_id + interval_code + open_time` 충돌 시 기존 candle을 갱신한다.

갱신 대상에는 OHLCV 값, Binance 원본 timestamp, source time unit, `source_file_id`, `updated_at`이 포함된다.
