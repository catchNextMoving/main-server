-- Block source writes during the initial backfill; reads remain available.
lock table trading_exchange_connection, trading_fill, trading_ledger_event,
    trading_wallet_transaction, trading_position_episode in share row exclusive mode;

create table trading_storage_summary (
    connection_id bigint primary key references trading_exchange_connection(id) on delete cascade,
    fill_count bigint not null default 0,
    ledger_count bigint not null default 0,
    wallet_count bigint not null default 0
);

create table trading_daily_trade_summary (
    connection_id bigint not null references trading_exchange_connection(id) on delete cascade,
    trading_date date not null,
    direction varchar(5) not null,
    trade_count bigint not null,
    winning_trade_count bigint not null,
    losing_trade_count bigint not null,
    breakeven_trade_count bigint not null,
    incomplete_financial_trade_count bigint not null,
    primary key (connection_id, trading_date, direction)
);

create table trading_daily_financial_summary (
    connection_id bigint not null references trading_exchange_connection(id) on delete cascade,
    source_kind varchar(8) not null,
    trading_date date not null,
    event_count bigint not null,
    realized_pnl numeric(38,18) not null,
    commission numeric(38,18) not null,
    funding_fee numeric(38,18) not null,
    deposits numeric(38,18) not null,
    withdrawals numeric(38,18) not null,
    primary key (connection_id, source_kind, trading_date)
);

create index idx_trading_episode_connection_closed_time
    on trading_position_episode(connection_id, closed_at) where status = 'CLOSED';

create view trading_financial_source as
select f.connection_id, 'FILL'::varchar source_kind, f.executed_at occurred_at,
       f.realized_pnl, case when f.commission_asset = s.quote_asset then f.commission else 0 end commission,
       0::numeric funding_fee, 0::numeric deposits, 0::numeric withdrawals
from trading_fill f join market_symbol s on s.id = f.market_symbol_id
union all
select connection_id, case event_type when 'FUNDING_FEE' then 'FUNDING' else 'TRANSFER' end,
       occurred_at, 0, 0,
       case when event_type = 'FUNDING_FEE' then amount else 0 end,
       case when event_type = 'FUTURES_WALLET_TRANSFER' and amount > 0 then amount else 0 end,
       case when event_type = 'FUTURES_WALLET_TRANSFER' and amount < 0 then -amount else 0 end
from trading_ledger_event where event_type in ('FUNDING_FEE', 'FUTURES_WALLET_TRANSFER');

insert into trading_storage_summary(connection_id, fill_count, ledger_count, wallet_count)
select c.id, coalesce(f.n,0), coalesce(l.n,0), coalesce(w.n,0)
from trading_exchange_connection c
left join (select connection_id, count(*) n from trading_fill group by connection_id) f on f.connection_id = c.id
left join (select connection_id, count(*) n from trading_ledger_event group by connection_id) l on l.connection_id = c.id
left join (select connection_id, count(*) n from trading_wallet_transaction group by connection_id) w on w.connection_id = c.id;

insert into trading_daily_trade_summary
select connection_id, (closed_at at time zone 'UTC')::date, direction,
       count(*), count(*) filter (where net_pnl > 0), count(*) filter (where net_pnl < 0),
       count(*) filter (where net_pnl = 0), count(*) filter (where not financials_complete)
from trading_position_episode where status = 'CLOSED' and closed_at is not null
group by connection_id, (closed_at at time zone 'UTC')::date, direction;

insert into trading_daily_financial_summary
select connection_id, source_kind, (occurred_at at time zone 'UTC')::date, count(*),
       sum(realized_pnl), sum(commission), sum(funding_fee), sum(deposits), sum(withdrawals)
from trading_financial_source
group by connection_id, source_kind, (occurred_at at time zone 'UTC')::date;

-- Transition tables contain only rows actually changed, including conflict-safe inserts.
-- Group deltas by account/day so bulk pruning does not update one summary row per source row.
create function trading_update_read_aggregates() returns trigger language plpgsql as $function$
declare
    images text;
    counter_column text;
    grouped text;
    contributions text;
begin
    if TG_OP = 'INSERT' then
        images := 'select n.*, 1::bigint weight from new_rows n';
    elsif TG_OP = 'DELETE' then
        images := 'select o.*, -1::bigint weight from old_rows o';
    else
        images := 'select n.*, 1::bigint weight from new_rows n union all select o.*, -1::bigint weight from old_rows o';
    end if;

    if TG_ARGV[0] <> 'EPISODE' then
        counter_column := case TG_ARGV[0] when 'FILL' then 'fill_count'
            when 'LEDGER' then 'ledger_count' else 'wallet_count' end;
        grouped := 'select r.connection_id, sum(r.weight) delta from (' || images || ') r '
            || 'join trading_exchange_connection c on c.id = r.connection_id '
            || 'group by r.connection_id having sum(r.weight) <> 0 order by r.connection_id';
        execute 'insert into trading_storage_summary(connection_id,' || counter_column || ') '
            || 'select connection_id, delta from (' || grouped || ') delta '
            || 'on conflict(connection_id) do update set ' || counter_column
            || ' = trading_storage_summary.' || counter_column || ' + excluded.' || counter_column;
    end if;

    if TG_ARGV[0] = 'FILL' then
        contributions := 'select r.connection_id, ''FILL''::varchar source_kind, '
            || '(r.executed_at at time zone ''UTC'')::date trading_date, r.weight, '
            || 'r.realized_pnl, case when r.commission_asset = s.quote_asset then r.commission else 0 end commission, '
            || '0::numeric funding_fee, 0::numeric deposits, 0::numeric withdrawals '
            || 'from (' || images || ') r join market_symbol s on s.id = r.market_symbol_id '
            || 'join trading_exchange_connection c on c.id = r.connection_id';
    elsif TG_ARGV[0] = 'LEDGER' then
        contributions := 'select r.connection_id, case r.event_type when ''FUNDING_FEE'' then ''FUNDING'' else ''TRANSFER'' end source_kind, '
            || '(r.occurred_at at time zone ''UTC'')::date trading_date, r.weight, 0::numeric realized_pnl, 0::numeric commission, '
            || 'case when r.event_type = ''FUNDING_FEE'' then r.amount else 0 end funding_fee, '
            || 'case when r.event_type = ''FUTURES_WALLET_TRANSFER'' and r.amount > 0 then r.amount else 0 end deposits, '
            || 'case when r.event_type = ''FUTURES_WALLET_TRANSFER'' and r.amount < 0 then -r.amount else 0 end withdrawals '
            || 'from (' || images || ') r join trading_exchange_connection c on c.id = r.connection_id '
            || 'where r.event_type in (''FUNDING_FEE'', ''FUTURES_WALLET_TRANSFER'')';
    end if;

    if contributions is not null then
        grouped := 'select connection_id, source_kind, trading_date, sum(weight) event_count, '
            || 'sum(weight * realized_pnl) realized_pnl, sum(weight * commission) commission, '
            || 'sum(weight * funding_fee) funding_fee, sum(weight * deposits) deposits, sum(weight * withdrawals) withdrawals '
            || 'from (' || contributions || ') delta group by connection_id, source_kind, trading_date '
            || 'having sum(weight) <> 0 or sum(weight * realized_pnl) <> 0 or sum(weight * commission) <> 0 '
            || 'or sum(weight * funding_fee) <> 0 or sum(weight * deposits) <> 0 or sum(weight * withdrawals) <> 0 '
            || 'order by connection_id, source_kind, trading_date';
        execute 'insert into trading_daily_financial_summary select * from (' || grouped || ') delta '
            || 'on conflict(connection_id,source_kind,trading_date) do update set '
            || 'event_count = trading_daily_financial_summary.event_count + excluded.event_count, '
            || 'realized_pnl = trading_daily_financial_summary.realized_pnl + excluded.realized_pnl, '
            || 'commission = trading_daily_financial_summary.commission + excluded.commission, '
            || 'funding_fee = trading_daily_financial_summary.funding_fee + excluded.funding_fee, '
            || 'deposits = trading_daily_financial_summary.deposits + excluded.deposits, '
            || 'withdrawals = trading_daily_financial_summary.withdrawals + excluded.withdrawals';
        execute 'delete from trading_daily_financial_summary d using (' || grouped || ') delta '
            || 'where d.connection_id = delta.connection_id and d.source_kind = delta.source_kind '
            || 'and d.trading_date = delta.trading_date and d.event_count = 0';
    end if;

    if TG_ARGV[0] = 'EPISODE' then
        grouped := 'select r.connection_id, (r.closed_at at time zone ''UTC'')::date trading_date, r.direction, '
            || 'sum(r.weight) trade_count, sum(case when r.net_pnl > 0 then r.weight else 0 end) winning_trade_count, '
            || 'sum(case when r.net_pnl < 0 then r.weight else 0 end) losing_trade_count, '
            || 'sum(case when r.net_pnl = 0 then r.weight else 0 end) breakeven_trade_count, '
            || 'sum(case when not r.financials_complete then r.weight else 0 end) incomplete_financial_trade_count '
            || 'from (' || images || ') r join trading_exchange_connection c on c.id = r.connection_id '
            || 'where r.status = ''CLOSED'' and r.closed_at is not null '
            || 'group by r.connection_id, (r.closed_at at time zone ''UTC'')::date, r.direction '
            || 'having sum(r.weight) <> 0 or sum(case when r.net_pnl > 0 then r.weight else 0 end) <> 0 '
            || 'or sum(case when r.net_pnl < 0 then r.weight else 0 end) <> 0 '
            || 'or sum(case when r.net_pnl = 0 then r.weight else 0 end) <> 0 '
            || 'or sum(case when not r.financials_complete then r.weight else 0 end) <> 0 '
            || 'order by r.connection_id, trading_date, r.direction';
        execute 'insert into trading_daily_trade_summary select * from (' || grouped || ') delta '
            || 'on conflict(connection_id,trading_date,direction) do update set '
            || 'trade_count = trading_daily_trade_summary.trade_count + excluded.trade_count, '
            || 'winning_trade_count = trading_daily_trade_summary.winning_trade_count + excluded.winning_trade_count, '
            || 'losing_trade_count = trading_daily_trade_summary.losing_trade_count + excluded.losing_trade_count, '
            || 'breakeven_trade_count = trading_daily_trade_summary.breakeven_trade_count + excluded.breakeven_trade_count, '
            || 'incomplete_financial_trade_count = trading_daily_trade_summary.incomplete_financial_trade_count + excluded.incomplete_financial_trade_count';
        execute 'delete from trading_daily_trade_summary d using (' || grouped || ') delta '
            || 'where d.connection_id = delta.connection_id and d.trading_date = delta.trading_date '
            || 'and d.direction = delta.direction and d.trade_count = 0';
    end if;
    return null;
end;
$function$;

create trigger trading_fill_aggregate_insert
    after insert on trading_fill referencing new table as new_rows
    for each statement execute function trading_update_read_aggregates('FILL');

create trigger trading_fill_aggregate_delete
    after delete on trading_fill referencing old table as old_rows
    for each statement execute function trading_update_read_aggregates('FILL');

create trigger trading_fill_aggregate_update
    after update on trading_fill referencing old table as old_rows new table as new_rows
    for each statement execute function trading_update_read_aggregates('FILL');

create trigger trading_ledger_event_aggregate_insert
    after insert on trading_ledger_event referencing new table as new_rows
    for each statement execute function trading_update_read_aggregates('LEDGER');

create trigger trading_ledger_event_aggregate_delete
    after delete on trading_ledger_event referencing old table as old_rows
    for each statement execute function trading_update_read_aggregates('LEDGER');

create trigger trading_ledger_event_aggregate_update
    after update on trading_ledger_event referencing old table as old_rows new table as new_rows
    for each statement execute function trading_update_read_aggregates('LEDGER');

create trigger trading_wallet_transaction_aggregate_insert
    after insert on trading_wallet_transaction referencing new table as new_rows
    for each statement execute function trading_update_read_aggregates('WALLET');

create trigger trading_wallet_transaction_aggregate_delete
    after delete on trading_wallet_transaction referencing old table as old_rows
    for each statement execute function trading_update_read_aggregates('WALLET');

create trigger trading_wallet_transaction_aggregate_update
    after update on trading_wallet_transaction referencing old table as old_rows new table as new_rows
    for each statement execute function trading_update_read_aggregates('WALLET');

create trigger trading_position_episode_aggregate_insert
    after insert on trading_position_episode referencing new table as new_rows
    for each statement execute function trading_update_read_aggregates('EPISODE');

create trigger trading_position_episode_aggregate_delete
    after delete on trading_position_episode referencing old table as old_rows
    for each statement execute function trading_update_read_aggregates('EPISODE');

create trigger trading_position_episode_aggregate_update
    after update on trading_position_episode referencing old table as old_rows new table as new_rows
    for each statement execute function trading_update_read_aggregates('EPISODE');
