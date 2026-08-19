set local lock_timeout = '30s';

alter table daily_market_data_run
    add column check_error_file_count integer not null default 0,
    add column source_candle_row_count bigint not null default 0;

alter table daily_market_data_symbol_run
    add column check_error_file_count integer not null default 0,
    add column source_candle_row_count bigint not null default 0;

alter table daily_market_data_expected_file
    add column check_error_message text;

alter table market_data_file
    add column deduplicated_row_count integer not null default 0,
    add column ingestion_warning_message text;

alter table daily_market_data_run
    drop constraint ck_daily_market_data_run_file_counts,
    add constraint ck_daily_market_data_run_file_counts
        check (
            expected_file_count >= 0
            and ready_file_count >= 0
            and missing_file_count >= 0
            and check_error_file_count >= 0
            and ready_file_count + missing_file_count + check_error_file_count = expected_file_count
        ),
    add constraint ck_daily_market_data_run_source_candle_rows
        check (source_candle_row_count >= 0);

alter table daily_market_data_symbol_run
    drop constraint ck_daily_market_data_symbol_run_counts,
    add constraint ck_daily_market_data_symbol_run_counts
        check (
            source_check_attempt_count >= 0
            and expected_file_count > 0
            and ready_file_count >= 0
            and missing_file_count >= 0
            and check_error_file_count >= 0
            and ready_file_count + missing_file_count + check_error_file_count = expected_file_count
            and pipeline_attempt_count >= 0
            and imported_file_count >= 0
            and failed_file_count >= 0
            and aggregated_row_count >= 0
            and generated_feature_count >= 0
            and affected_feature_count >= 0
            and skipped_feature_count >= 0
        ),
    add constraint ck_daily_market_data_symbol_run_source_candle_rows
        check (source_candle_row_count >= 0);

alter table daily_market_data_expected_file
    drop constraint ck_daily_market_data_expected_file_status,
    add constraint ck_daily_market_data_expected_file_status
        check (status in ('PENDING', 'MISSING_ZIP', 'MISSING_CHECKSUM', 'CHECK_ERROR', 'READY'));

alter table market_data_file
    add constraint ck_market_data_file_deduplicated_row_count
        check (
            deduplicated_row_count >= 0
            and (row_count is null or deduplicated_row_count <= row_count)
        ),
    add constraint ck_market_data_file_ingestion_warning
        check (
            (deduplicated_row_count = 0 and ingestion_warning_message is null)
            or (deduplicated_row_count > 0 and ingestion_warning_message is not null)
        );
