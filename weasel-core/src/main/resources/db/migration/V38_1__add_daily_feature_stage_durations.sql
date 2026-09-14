-- Independent of search V2 (V39); preserve its later migration order on V1 deployments.
alter table daily_market_data_symbol_run
    add column feature_preparation_duration_ms bigint,
    add column feature_queue_duration_ms bigint,
    add column feature_write_duration_ms bigint,
    add constraint ck_daily_symbol_feature_durations check (
        (feature_preparation_duration_ms is null and feature_queue_duration_ms is null and feature_write_duration_ms is null)
        or (feature_preparation_duration_ms is not null and feature_queue_duration_ms is not null
            and feature_write_duration_ms is not null and feature_preparation_duration_ms >= 0
            and feature_queue_duration_ms >= 0 and feature_write_duration_ms >= 0)
    );
