alter table daily_market_data_batch_execution
    add constraint ck_daily_market_data_batch_execution_terminal_timing
        check (
            (completed_at is null and duration_ms is null)
            or (completed_at is not null and duration_ms is not null)
        );

alter table daily_market_data_batch_execution_target
    drop constraint fk_daily_market_data_batch_execution_target_run,
    add constraint fk_daily_market_data_batch_execution_target_run_day
        foreign key (daily_run_id, target_day)
        references daily_market_data_run(id, target_day),
    add constraint ck_daily_market_data_batch_execution_target_timing
        check (
            (completed_at is null and duration_ms is null)
            or (started_at is not null and completed_at is not null and duration_ms is not null)
        );
