alter table market_data_file
    add column claimed_at timestamptz,
    add column lease_until timestamptz,
    add column next_attempt_at timestamptz,
    add column attempt_count integer not null default 0,
    add column version bigint not null default 0,
    add constraint ck_market_data_file_attempt_count
        check (attempt_count >= 0);

create index idx_market_data_file_ingestion_queue
    on market_data_file (status, next_attempt_at, lease_until, attempt_count, period_start);
