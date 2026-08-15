alter table daily_market_data_run
    add column pipeline_failure_limit integer not null default 3;

alter table daily_market_data_run
    add constraint ck_daily_market_data_run_pipeline_failure_limit
        check (pipeline_failure_limit > 0);

alter table daily_market_data_symbol_run
    drop constraint ck_daily_market_data_symbol_run_pipeline_failure_count;

alter table daily_market_data_symbol_run
    add constraint ck_daily_market_data_symbol_run_pipeline_failure_count
        check (consecutive_pipeline_failure_count >= 0);

create index idx_market_symbol_admin_lifecycle_scope
    on market_symbol (asset_class, exchange, first_seen_at, id);

create index idx_market_symbol_admin_lifecycle_current
    on market_symbol (
        asset_class,
        exchange,
        missing_observation_count,
        first_seen_at,
        id
    )
    where status <> 'DELISTED';

create index idx_market_symbol_status_history_admin_lifecycle
    on market_symbol_status_history (status, observed_at, market_symbol_id, id);
