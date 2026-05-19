# Kline Candle

## 목적
`kline_candle`은 과거 차트 유사도 검색에 사용할 정규화된 OHLCV 데이터를 저장한다.

## 식별자
candle은 아래 조합으로 식별한다.

```text
market_symbol_id + interval_code + open_time
```

`market_symbol_id`는 exchange, market type, symbol 정보를 가진 `market_symbol`을 참조한다.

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
- timestamp는 UTC instant로 저장한다.
- `open_time`을 candle 시작 시각의 기준값으로 사용한다.
- `close_time`은 원본 metadata와 검증 보조값으로 사용한다.
- Binance 원본 데이터가 millisecond 또는 microsecond일 수 있으므로 `source_open_time`, `source_close_time`, `source_time_unit`을 보존한다.

## 파티션 정책
- candle은 `open_time` 기준 월별 파티션에 저장한다.
- 각 월별 파티션에는 해당 월의 모든 symbol과 interval이 함께 저장된다.
