alter table kline_interval alter column duration_minutes drop not null;

insert into kline_interval (code, duration_minutes, enabled, created_at, updated_at)
values
    ('1M', null, true, current_timestamp, current_timestamp),
    ('1y', null, true, current_timestamp, current_timestamp);

alter table kline_interval add constraint ck_kline_interval_duration
    check (
        (code in ('1M', '1y') and duration_minutes is null)
        or (code not in ('1M', '1y') and duration_minutes is not null and duration_minutes > 0)
    );

-- Preserve existing counts without rewriting every historical candle partition.
alter table kline_candle rename column trade_count to legacy_trade_count;
alter table kline_candle add column trade_count bigint;

alter table kline_candle add column is_complete boolean not null default true;
