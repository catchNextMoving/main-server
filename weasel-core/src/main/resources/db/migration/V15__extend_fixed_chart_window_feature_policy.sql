do $$
declare
    target_window_size integer;
    target_interval text;
    parent_table text;
    partition_table text;
begin
    foreach target_window_size in array array[12, 24, 48, 72, 96, 120, 144]
    loop
        parent_table := format('chart_window_feature_fixed_%s', target_window_size);

        execute format(
            'alter table %I add constraint %I check (
                interval_code not in (''5m'', ''15m'', ''30m'')
                or (
                    market_type in (''SPOT'', ''USD_M_FUTURES'')
                    and symbol in (''BTCUSDT'', ''ETHUSDT'')
                )
            )',
            parent_table,
            'ck_' || parent_table || '_short_crypto_scope'
        );

        foreach target_interval in array array['5m', '15m', '30m']
        loop
            partition_table := parent_table || '_' || target_interval;
            execute format(
                'create table %I partition of %I for values in (%L)',
                partition_table,
                parent_table,
                target_interval
            );
            execute format(
                'create index %I on %I using hnsw (embedding vector_l2_ops)',
                'idx_' || partition_table || '_embedding_hnsw',
                partition_table
            );
        end loop;
    end loop;
end $$;

do $$
declare
    target_window_size integer;
    vector_dimension integer;
    target_interval text;
    parent_table text;
    partition_table text;
begin
    foreach target_window_size in array array[168, 192, 216, 240]
    loop
        vector_dimension := target_window_size * 4;
        parent_table := format('chart_window_feature_fixed_%s', target_window_size);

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
                embedding vector(%s) not null,
                price_change_pct double precision,
                volatility double precision,
                avg_quote_volume numeric(38, 18),
                max_quote_volume numeric(38, 18),
                total_quote_volume numeric(38, 18),
                volume_spike_ratio double precision,
                volume_trend_slope double precision,
                created_at timestamptz not null,
                updated_at timestamptz not null,
                constraint %I
                    primary key (market_symbol_id, interval_code, window_start_time, feature_version),
                constraint %I
                    foreign key (market_symbol_id) references market_symbol(id),
                constraint %I
                    foreign key (interval_code) references kline_interval(code),
                constraint %I
                    check (window_size = %s),
                constraint %I
                    check (window_end_time > window_start_time)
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
            'idx_' || parent_table || '_lookup',
            parent_table
        );
        execute format(
            'create index %I on %I (market_type, symbol, interval_code, window_start_time)',
            'idx_' || parent_table || '_symbol_lookup',
            parent_table
        );

        foreach target_interval in array array['1d', '3d', '1w']
        loop
            partition_table := parent_table || '_' || target_interval;
            execute format(
                'create table %I partition of %I for values in (%L)',
                partition_table,
                parent_table,
                target_interval
            );
            execute format(
                'create index %I on %I using hnsw (embedding vector_l2_ops)',
                'idx_' || partition_table || '_embedding_hnsw',
                partition_table
            );
        end loop;
    end loop;
end $$;
