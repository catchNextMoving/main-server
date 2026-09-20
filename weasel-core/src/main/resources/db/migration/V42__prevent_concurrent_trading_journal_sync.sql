create unique index uk_trading_sync_active_connection on trading_sync_job(connection_id)
    where status in ('QUEUED', 'RUNNING');
