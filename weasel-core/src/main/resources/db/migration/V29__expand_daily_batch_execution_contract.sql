alter table daily_market_data_batch_execution
    add column current_stage varchar(40),
    add column current_target_day date,
    add column planned_target_count integer not null default 0,
    add column completed_target_count integer not null default 0;

alter table daily_market_data_batch_execution_target
    add column selection_reason varchar(20) not null default 'BACKLOG',
    add column status varchar(40) not null default 'PLANNED',
    add column started_at timestamptz,
    add column completed_at timestamptz,
    add column duration_ms bigint;

update daily_market_data_batch_execution_target target
set status = run.status,
    started_at = run.target_started_at,
    completed_at = run.target_completed_at,
    duration_ms = run.target_duration_ms
from daily_market_data_run run
where run.id = target.daily_run_id;

update daily_market_data_batch_execution execution
set planned_target_count = counts.planned_target_count,
    completed_target_count = counts.completed_target_count
from (
    select
        batch_execution_id,
        count(*)::integer as planned_target_count,
        count(completed_at)::integer as completed_target_count
    from daily_market_data_batch_execution_target
    group by batch_execution_id
) counts
where execution.id = counts.batch_execution_id;

alter table daily_market_data_batch_execution
    add constraint ck_daily_market_data_batch_execution_target_counts
        check (
            planned_target_count >= 0
            and completed_target_count >= 0
            and completed_target_count <= planned_target_count
        );

alter table daily_market_data_batch_execution_target
    add constraint ck_daily_market_data_batch_execution_target_reason
        check (selection_reason in ('REQUESTED', 'BACKLOG')),
    add constraint ck_daily_market_data_batch_execution_target_duration
        check (duration_ms is null or duration_ms >= 0),
    add constraint ck_daily_market_data_batch_execution_target_completion
        check (completed_at is null or (started_at is not null and completed_at >= started_at));

create index idx_daily_market_data_batch_execution_status_started
    on daily_market_data_batch_execution (status, started_at desc, id desc);
