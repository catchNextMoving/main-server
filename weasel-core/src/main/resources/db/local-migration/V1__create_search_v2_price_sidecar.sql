insert into search_engine_definition (
    engine_id, display_name, enabled, admin_selectable, default_engine, required_artifact_count
) values ('v2', 'Search V2 - price shape', true, true, false, 68)
on conflict (engine_id) do update set
    display_name = excluded.display_name,
    required_artifact_count = excluded.required_artifact_count,
    updated_at = current_timestamp;

create or replace function chart_window_price_embedding_v2(source_embedding vector)
returns vector
language sql
immutable strict parallel safe
as $$
    select array_agg(component order by position)::vector
    from unnest(source_embedding::real[]) with ordinality as channels(component, position)
    where (position - 1) % 4 = 0
$$;

do $$
declare
    target_window_size integer;
    vector_dimension integer;
    target_interval text;
    parent_table text;
    partition_table text;
    supported_intervals text[];
begin
    foreach target_window_size in array array[12, 24, 48, 72, 96, 120, 144, 168, 192, 216, 240]
    loop
        vector_dimension := target_window_size;
        parent_table := format('chart_window_price_feature_v2_%s', target_window_size);
        supported_intervals := case
            when target_window_size <= 144 then array['5m', '15m', '30m', '1h', '4h', '1d', '3d', '1w']
            else array['1d', '3d', '1w']
        end;

        if to_regclass(parent_table) is null then
            execute format(
                'create table %I (
                market_symbol_id bigint not null,
                exchange varchar(30) not null,
                market_type varchar(30) not null,
                symbol varchar(40) not null,
                interval_code varchar(10) not null,
                window_size integer not null,
                window_start_time timestamptz not null,
                window_end_time timestamptz not null,
                feature_version varchar(40) not null,
                price_embedding vector(%s) not null,
                source_created_at timestamptz not null,
                source_updated_at timestamptz not null,
                updated_at timestamptz not null default current_timestamp,
                constraint %I primary key (
                    market_symbol_id, interval_code, window_start_time, feature_version
                ),
                constraint %I foreign key (market_symbol_id) references market_symbol(id),
                constraint %I foreign key (interval_code) references kline_interval(code),
                constraint %I check (window_size = %s),
                constraint %I check (window_end_time > window_start_time)
            ) partition by list (interval_code)',
                parent_table,
                vector_dimension,
                'pk_' || parent_table,
                'fk_' || parent_table || '_market_symbol_id',
                'fk_' || parent_table || '_interval_code',
                'ck_' || parent_table || '_window_size',
                target_window_size,
                'ck_' || parent_table || '_window_time'
            );

            execute format(
                'create index %I on %I (feature_version, interval_code, window_start_time)',
                'idx_' || parent_table || '_lookup', parent_table
            );
            execute format(
                'create index %I on %I (market_type, symbol, interval_code, window_start_time)',
                'idx_' || parent_table || '_symbol_lookup', parent_table
            );
        end if;

        foreach target_interval in array supported_intervals
        loop
            partition_table := parent_table || '_' || target_interval;
            if to_regclass(partition_table) is null then
                execute format(
                    'create table %I partition of %I for values in (%L)',
                    partition_table, parent_table, target_interval
                );
            end if;

            insert into search_engine_artifact_build (
                engine_id, artifact_key, shard_key, status, checkpoint_json
            ) values (
                'v2',
                'price-v1',
                target_window_size || ':' || target_interval,
                'PENDING',
                jsonb_build_object(
                    'windowSize', target_window_size,
                    'intervalCode', target_interval,
                    'lastMarketSymbolId', null
                )
            ) on conflict (engine_id, artifact_key, shard_key) do nothing;
        end loop;
    end loop;
end $$;

comment on function chart_window_price_embedding_v2(vector) is
    'Local V2 experiment projection from chart-window-v1 OHLC to normalized close price.';
