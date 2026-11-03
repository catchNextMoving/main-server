-- Schema only. Historical copy, vector indexes and activation are separate operator jobs.
do $$
declare vector_schema text;
begin
    select n.nspname into vector_schema
    from pg_extension e join pg_namespace n on n.oid = e.extnamespace
    where e.extname = 'vector';
    if vector_schema is null then raise exception 'V2 requires the existing vector extension'; end if;
    perform set_config('search_path', format('%I,%I', current_schema(), vector_schema), true);
end $$;

insert into search_engine_definition (
    engine_id, display_name, enabled, admin_selectable, default_engine, required_artifact_count
) values ('v2', 'Search V2 - price shape', true, true, false, 56)
on conflict (engine_id) do update set
    required_artifact_count = excluded.required_artifact_count,
    updated_at = current_timestamp;

create or replace function chart_window_price_embedding_v2(source_embedding vector)
returns vector language sql immutable strict parallel safe
set search_path from current
as $$
    select array_agg(component order by position)::vector
    from unnest(source_embedding::real[]) with ordinality as channels(component, position)
    where (position - 1) % 4 = 0
$$;

do $$
declare
    target_size integer;
    target_interval text;
    parent_table text;
    leaf_table text;
    parent_oid oid;
    leaf_oid oid;
begin
    foreach target_size in array array[12, 24, 48, 72, 96, 120, 144]
    loop
        parent_table := 'chart_window_price_feature_v2_' || target_size;
        if to_regclass(parent_table) is null then
            execute format(
                'create table %I (
                    market_symbol_id bigint not null references market_symbol(id),
                    exchange varchar(30) not null,
                    market_type varchar(30) not null,
                    symbol varchar(40) not null,
                    interval_code varchar(10) not null references kline_interval(code),
                    window_size integer not null check (window_size = %s),
                    window_start_time timestamptz not null,
                    window_end_time timestamptz not null,
                    feature_version varchar(40) not null,
                    price_embedding vector(%s) not null,
                    source_created_at timestamptz not null,
                    source_updated_at timestamptz not null,
                    updated_at timestamptz not null default current_timestamp,
                    primary key (market_symbol_id, interval_code, window_start_time, feature_version),
                    check (window_end_time > window_start_time)
                ) partition by list (interval_code)', parent_table, target_size, target_size
            );
            execute format('create index %I on %I (feature_version, interval_code, window_start_time)',
                'idx_' || parent_table || '_lookup', parent_table);
            execute format('create index %I on %I (market_type, symbol, interval_code, window_start_time)',
                'idx_' || parent_table || '_symbol_lookup', parent_table);
        end if;
        parent_oid := to_regclass(parent_table);
        if not exists (
            select 1 from pg_class c join pg_attribute a on a.attrelid = c.oid
            where c.oid = parent_oid and c.relkind = 'p'
              and pg_get_partkeydef(c.oid) = 'LIST (interval_code)'
              and a.attname = 'price_embedding' and a.atttypmod = target_size
              and a.atttypid = 'vector'::regtype and a.attnotnull
        ) then
            raise exception 'Incompatible existing V2 sidecar: %', parent_table;
        end if;

        foreach target_interval in array array['5m', '15m', '30m', '1h', '4h', '1d', '3d', '1w']
        loop
            leaf_table := parent_table || '_' || target_interval;
            if to_regclass(leaf_table) is null then
                execute format('create table %I partition of %I for values in (%L)',
                    leaf_table, parent_table, target_interval);
            end if;
            leaf_oid := to_regclass(leaf_table);
            if not exists (
                select 1 from pg_inherits i join pg_class c on c.oid = i.inhrelid
                where i.inhparent = parent_oid and i.inhrelid = leaf_oid
                  and pg_get_expr(c.relpartbound, c.oid) = format('FOR VALUES IN (%L)', target_interval)
            ) then
                raise exception 'Incompatible V2 partition: %', leaf_table;
            end if;
            insert into search_engine_artifact_build (
                engine_id, artifact_key, shard_key, status, checkpoint_json
            ) values (
                'v2', 'price-v1', target_size || ':' || target_interval, 'PENDING',
                jsonb_build_object('windowSize', target_size, 'intervalCode', target_interval,
                    'featureVersion', 'chart-window-v1', 'lastMarketSymbolId', null)
            ) on conflict (engine_id, artifact_key, shard_key) do update set
                checkpoint_json = search_engine_artifact_build.checkpoint_json
                    || jsonb_build_object('featureVersion', 'chart-window-v1');
        end loop;
    end loop;
end $$;

-- Retain legacy experiment tables/data; the current Python engine does not use these lengths.
update search_engine_artifact_build
set status = 'RETIRED', updated_at = current_timestamp
where engine_id = 'v2' and artifact_key = 'price-v1'
  and (checkpoint_json ->> 'windowSize')::integer in (168, 192, 216, 240);

comment on function chart_window_price_embedding_v2(vector) is
    'Price-channel projection from chart-window-v1 features; historical copy is operator-owned.';
