alter table trading_sync_job add column execution_owner varchar(100);
alter table trading_sync_job add column execution_token uuid;
alter table trading_sync_job add column execution_lease_until timestamptz;
alter table trading_sync_job add column execution_as_of timestamptz;
alter table trading_sync_job add column available_at timestamptz not null default current_timestamp;

update trading_sync_job set execution_as_of = coalesce(rate_limit_as_of, requested_to);
-- Stop legacy workers before migrating when legacy jobs exist: they have no ownership token.
-- With no legacy jobs or sync activity during the rollout, normal Blue/Green is safe.
update trading_sync_job set status = 'QUEUED' where status = 'RUNNING';

create index idx_trading_sync_execution_due on trading_sync_job(available_at, created_at)
    where status = 'QUEUED';
create index idx_trading_sync_execution_expired on trading_sync_job(execution_lease_until)
    where status = 'RUNNING';
alter table trading_async_download_window add column poll_attempt_count integer not null default 0;
