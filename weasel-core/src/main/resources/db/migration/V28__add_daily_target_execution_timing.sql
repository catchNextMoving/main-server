alter table daily_market_data_run
    add column target_started_at timestamptz,
    add column target_completed_at timestamptz,
    add column target_duration_ms bigint;

alter table daily_market_data_run
    add constraint ck_daily_market_data_run_target_timing
        check (
            (target_started_at is null and target_completed_at is null and target_duration_ms is null)
            or (
                target_started_at is not null
                and target_completed_at is not null
                and target_completed_at >= target_started_at
                and target_duration_ms >= 0
            )
        );
