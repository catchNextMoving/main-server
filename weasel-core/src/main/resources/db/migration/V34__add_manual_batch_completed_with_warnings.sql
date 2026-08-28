set local lock_timeout = '30s';

alter table daily_market_data_manual_request
    drop constraint ck_daily_market_data_manual_request_status;

alter table daily_market_data_manual_request
    add constraint ck_daily_market_data_manual_request_status
        check (status in (
            'QUEUED', 'LAUNCH_REQUESTED', 'LAUNCH_FAILED', 'WAITING_FOR_LOCK',
            'RUNNING', 'COMPLETED', 'COMPLETED_WITH_WARNINGS', 'FAILED'
        ));
