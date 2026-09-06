set local lock_timeout = '30s';

alter table market_data_file
    drop constraint ck_market_data_file_ingestion_warning,
    add constraint ck_market_data_file_ingestion_warning
        check (
            (deduplicated_row_count = 0 or ingestion_warning_message is not null)
            and (ingestion_warning_message is null or ingestion_warning_message ~ '[^[:space:]]')
        );
