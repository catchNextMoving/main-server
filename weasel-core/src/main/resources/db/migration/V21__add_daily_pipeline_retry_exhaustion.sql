alter table daily_market_data_run
    drop constraint ck_daily_market_data_run_status;

alter table daily_market_data_run
    add constraint ck_daily_market_data_run_status
        check (status in (
            'PREPARING',
            'WAITING_SOURCE',
            'READY',
            'SOURCE_NOT_READY',
            'STALE',
            'INGESTING',
            'AGGREGATING',
            'GENERATING_FEATURES',
            'COMPLETED',
            'FAILED',
            'RETRY_EXHAUSTED'
        ));

alter table daily_market_data_symbol_run
    drop constraint ck_daily_market_data_symbol_run_status;

alter table daily_market_data_symbol_run
    add constraint ck_daily_market_data_symbol_run_status
        check (status in (
            'PREPARING',
            'WAITING_SOURCE',
            'READY',
            'SOURCE_NOT_READY',
            'STALE',
            'INGESTING',
            'AGGREGATING',
            'GENERATING_FEATURES',
            'COMPLETED',
            'FAILED',
            'RETRY_EXHAUSTED'
        ));

alter table daily_market_data_symbol_run
    add column consecutive_pipeline_failure_count integer not null default 0,
    add column retry_exhausted_at timestamptz;

alter table daily_market_data_symbol_run
    add constraint ck_daily_market_data_symbol_run_pipeline_failure_count
        check (consecutive_pipeline_failure_count between 0 and 3);

alter table daily_market_data_run
    alter column source_stale_attempts set default 6;

update daily_market_data_run
set source_delay_warning_attempts = 3,
    source_stale_attempts = 6
where status in ('PREPARING', 'WAITING_SOURCE', 'SOURCE_NOT_READY');
