alter table trading_sync_job add column archive_retry_at timestamptz;
alter table trading_sync_job add column history_parent_job_id uuid references trading_sync_job(id);
create unique index uk_trading_history_parent on trading_sync_job(history_parent_job_id)
    where history_parent_job_id is not null;
alter table trading_sync_job drop constraint ck_trading_sync_status;
alter table trading_sync_job add constraint ck_trading_sync_status
    check (status in ('QUEUED', 'RUNNING', 'COMPLETED', 'PARTIALLY_COMPLETED', 'FAILED',
                      'WAITING_QUOTA', 'WAITING_RATE_LIMIT'));
create index idx_trading_history_quota_due on trading_sync_job(archive_retry_at)
    where status = 'WAITING_QUOTA';

-- Preserve existing downloads and quota usage, but finish the user-facing run.
insert into trading_sync_job (
    id, connection_id, sync_type, status, requested_from, requested_to,
    history_parent_job_id, archive_retry_at, created_at
)
select gen_random_uuid(), j.connection_id, 'BACKFILL', 'WAITING_QUOTA',
       min(w.range_start), max(w.range_end), j.id,
       (date_trunc('month', greatest(j.created_at, j.started_at, max(w.updated_at)) at time zone 'UTC')
        + interval '1 month') at time zone 'UTC',
       current_timestamp
from trading_sync_job j join trading_async_download_window w on w.sync_job_id = j.id
where j.status = 'WAITING_QUOTA' and j.history_parent_job_id is null and w.status <> 'IMPORTED'
group by j.id;

insert into trading_async_download_window (
    sync_job_id, download_kind, range_start, range_end, download_id, status,
    attempt_count, next_poll_at, expires_at, last_error_code, created_at, updated_at
)
select child.id, w.download_kind, w.range_start, w.range_end, w.download_id, w.status,
       w.attempt_count, w.next_poll_at, w.expires_at, w.last_error_code, current_timestamp, current_timestamp
from trading_sync_job child join trading_async_download_window w on w.sync_job_id = child.history_parent_job_id
where w.status <> 'IMPORTED';

update trading_sync_job parent set status = 'PARTIALLY_COMPLETED', completed_at = current_timestamp,
    archive_retry_at = child.archive_retry_at
from trading_sync_job child where child.history_parent_job_id = parent.id and parent.status = 'WAITING_QUOTA';

update trading_sync_job j set status = 'COMPLETED', completed_at = current_timestamp
where j.status = 'WAITING_QUOTA' and j.history_parent_job_id is null
    and not exists (select 1 from trading_async_download_window w
                    where w.sync_job_id = j.id and w.status <> 'IMPORTED');
