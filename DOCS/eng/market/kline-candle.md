# Kline Candle

## Purpose
`kline_candle` stores normalized OHLCV records used for historical chart similarity search.

## Identity
A candle is identified by:

```text
market_symbol_id + interval_code + open_time
```

`market_symbol_id` points to `market_symbol`, which contains exchange, market type, and symbol.

## Binance CSV Mapping
The Binance kline CSV fields should map to:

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

Ignore fields that Binance marks as unused.

## Time Policy
- Store timestamps as UTC instants.
- Treat `open_time` as the canonical candle start time.
- Use `close_time` only as source metadata and validation support.
- Keep `source_open_time`, `source_close_time`, and `source_time_unit` so Binance millisecond and microsecond source data can both be audited.

## Partition Policy
- Candles are stored in monthly partitions by `open_time`.
- Each monthly partition contains every symbol and interval for that month.
