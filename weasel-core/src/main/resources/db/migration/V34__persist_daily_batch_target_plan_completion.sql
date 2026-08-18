alter table daily_market_data_batch_execution
    add column targets_planned_at timestamptz;

update daily_market_data_batch_execution
set targets_planned_at = started_at;

alter table daily_market_data_batch_execution
    add constraint ck_daily_market_data_batch_execution_plan_time
        check (targets_planned_at is null or targets_planned_at >= started_at);
