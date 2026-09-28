alter table trading_sync_job add column rate_limit_retry_at timestamptz;
alter table trading_sync_job add column rate_limit_as_of timestamptz;
alter table trading_sync_job drop constraint ck_trading_sync_status;
alter table trading_sync_job add constraint ck_trading_sync_status
    check (status in ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'WAITING_QUOTA', 'WAITING_RATE_LIMIT'));
drop index uk_trading_sync_active_connection;
create unique index uk_trading_sync_active_connection on trading_sync_job(connection_id)
    where status in ('QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT');
create index idx_trading_sync_rate_limit_due on trading_sync_job(rate_limit_retry_at)
    where status = 'WAITING_RATE_LIMIT';

-- Temporary successful history-page responses, without signed URLs/API keys.
-- Cleared after completion, quota pause, or disconnect; failed jobs retain them for retry.
create table trading_sync_http_checkpoint (
    sync_job_id uuid not null references trading_sync_job(id) on delete cascade,
    request_hash varchar(64) not null,
    response_json text not null,
    created_at timestamptz not null default current_timestamp,
    primary key (sync_job_id, request_hash)
);
create index idx_trading_sync_http_checkpoint_created on trading_sync_http_checkpoint(created_at);
