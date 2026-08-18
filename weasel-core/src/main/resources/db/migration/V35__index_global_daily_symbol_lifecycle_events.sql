create index idx_daily_market_symbol_lifecycle_event_occurred
    on daily_market_symbol_lifecycle_event (occurred_at desc, id desc);

create index idx_daily_market_symbol_lifecycle_event_type_occurred
    on daily_market_symbol_lifecycle_event (event_type, occurred_at desc, id desc);
