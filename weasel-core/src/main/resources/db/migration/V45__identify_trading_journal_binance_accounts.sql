alter table trading_exchange_connection
    add column binance_account_alias varchar(100);

create unique index uk_trading_connection_active_binance_account
    on trading_exchange_connection (exchange, market_type, binance_account_alias)
    where status = 'ACTIVE' and binance_account_alias is not null;
