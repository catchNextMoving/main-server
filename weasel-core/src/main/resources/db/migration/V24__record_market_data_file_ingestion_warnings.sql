alter table market_data_file
    add column deduplicated_row_count integer not null default 0,
    add column ingestion_warning_message text;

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
