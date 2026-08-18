create index idx_market_symbol_admin_lifecycle_current_state
    on market_symbol (
        asset_class,
        exchange,
        status,
        missing_observation_count,
        last_seen_at desc,
        id desc
    );

create index idx_market_symbol_status_history_current_delisted
    on market_symbol_status_history (
        market_symbol_id,
        observed_at desc,
        id desc
    )
    include (provider_status)
    where status = 'DELISTED';
