# Kline Candle

## Purpose
`kline_candle` stores normalized OHLCV records used for historical chart similarity search.

## Identity
A candle is identified by:

```text
exchange + market_type + symbol + interval + open_time
```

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
