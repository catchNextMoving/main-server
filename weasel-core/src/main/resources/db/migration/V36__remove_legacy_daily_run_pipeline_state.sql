set local lock_timeout = '30s';

alter table daily_market_data_run
    drop constraint ck_daily_market_data_run_pipeline_counts;

alter table daily_market_data_run
    add constraint ck_daily_market_data_run_pipeline_counts
        check (
            imported_file_count >= 0
            and failed_file_count >= 0
            and aggregated_row_count >= 0
            and generated_feature_count >= 0
            and affected_feature_count >= 0
            and skipped_feature_count >= 0
        );

alter table daily_market_data_run
    drop column pipeline_execution_token,
    drop column pipeline_lease_until,
    drop column pipeline_attempt_count,
    drop column ingestion_started_at,
    drop column ingestion_completed_at,
    drop column aggregation_started_at,
    drop column aggregation_completed_at,
    drop column feature_started_at,
    drop column feature_completed_at;
