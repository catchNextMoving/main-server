create table trading_symbol_summary (
    connection_id bigint not null references trading_exchange_connection(id) on delete cascade,
    market_symbol_id bigint not null references market_symbol(id),
    pnl_asset varchar(20) not null,
    closed_episode_count bigint not null,
    gross_profit numeric(38, 18) not null,
    gross_loss numeric(38, 18) not null,
    net_pnl numeric(38, 18) not null,
    incomplete_financial_episode_count bigint not null,
    updated_at timestamptz not null,
    primary key (connection_id, market_symbol_id, pnl_asset)
);

insert into trading_symbol_summary (
    connection_id, market_symbol_id, pnl_asset, closed_episode_count,
    gross_profit, gross_loss, net_pnl, incomplete_financial_episode_count, updated_at
)
select e.connection_id, e.market_symbol_id, e.pnl_asset, count(*),
       sum(case when e.net_pnl > 0 then e.net_pnl else 0 end),
       sum(case when e.net_pnl < 0 then -e.net_pnl else 0 end),
       sum(e.net_pnl),
       count(*) filter (where not e.financials_complete), current_timestamp
from trading_position_episode e
where e.status = 'CLOSED' and e.closed_at is not null and e.pnl_asset is not null
group by e.connection_id, e.market_symbol_id, e.pnl_asset;
