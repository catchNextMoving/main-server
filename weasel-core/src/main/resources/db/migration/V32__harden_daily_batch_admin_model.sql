alter table daily_market_data_batch_execution
    add column heartbeat_at timestamptz,
    add column lease_until timestamptz;

update daily_market_data_batch_execution
set heartbeat_at = coalesce(completed_at, started_at),
    lease_until = case
        when completed_at is not null then completed_at
        else started_at + interval '2 hours'
    end;

update daily_market_data_batch_execution
set current_stage = 'PROCESSING_TARGET'
where current_stage = 'INGESTING';

alter table daily_market_data_batch_execution
    alter column heartbeat_at set not null,
    alter column lease_until set not null,
    add constraint ck_daily_market_data_batch_execution_status
        check (status in (
            'UNKNOWN', 'STARTING', 'STARTED', 'STOPPING', 'STOPPED', 'FAILED', 'COMPLETED', 'ABANDONED'
        )),
    add constraint ck_daily_market_data_batch_execution_stage
        check (current_stage is null or current_stage in (
            'PREPARING', 'PROCESSING_TARGET', 'COORDINATING', 'FINALIZING'
        )),
    add constraint ck_daily_market_data_batch_execution_lease
        check (lease_until >= heartbeat_at);

alter table daily_market_data_batch_execution_target
    add constraint ck_daily_market_data_batch_execution_target_status
        check (status in (
            'PLANNED', 'PROCESSING_TARGET', 'PREPARING', 'WAITING_SOURCE', 'SOURCE_NOT_READY', 'READY',
            'INGESTING', 'AGGREGATING', 'GENERATING_FEATURES', 'COMPLETED', 'STALE', 'FAILED', 'RETRY_EXHAUSTED'
        ));

alter table daily_market_data_run
    drop column target_started_at,
    drop column target_completed_at,
    drop column target_duration_ms,
    add constraint uk_daily_market_data_run_id_target_day unique (id, target_day);

alter table daily_market_symbol_lifecycle_event
    drop constraint fk_daily_market_symbol_lifecycle_event_run,
    add constraint fk_daily_market_symbol_lifecycle_event_run_target
        foreign key (daily_run_id, target_day)
        references daily_market_data_run(id, target_day),
    add constraint ck_daily_market_symbol_lifecycle_event_reason
        check (
            (event_type = 'NEW' and reason_code is null)
            or (
                event_type = 'UNSUPPORTED_COMPLETED'
                and reason_code in ('PROVIDER_STATUS_DELISTED', 'MISSING_FROM_EXCHANGE_INFO_CONFIRMED')
            )
        );

drop index idx_daily_market_symbol_lifecycle_event_target;
create index idx_daily_market_symbol_lifecycle_event_target_occurred
    on daily_market_symbol_lifecycle_event (target_day, occurred_at desc, id desc);
create index idx_daily_market_symbol_lifecycle_event_target_type_occurred
    on daily_market_symbol_lifecycle_event (target_day, event_type, occurred_at desc, id desc);

drop index idx_daily_market_data_batch_execution_status_started;
create index idx_daily_market_data_batch_execution_active_lease
    on daily_market_data_batch_execution (status, lease_until, started_at desc, id desc);

drop index idx_daily_market_data_batch_execution_target_day;
drop index idx_market_symbol_admin_lifecycle_scope;
drop index idx_market_symbol_status_history_admin_lifecycle;
