-- Apply while the old API and batch processes are stopped.
-- Preserve authoritative bigint values, including zero, and fill only missing counts.
update kline_candle
set trade_count = legacy_trade_count::bigint
where trade_count is null
  and legacy_trade_count is not null;

alter table kline_candle drop column legacy_trade_count;
