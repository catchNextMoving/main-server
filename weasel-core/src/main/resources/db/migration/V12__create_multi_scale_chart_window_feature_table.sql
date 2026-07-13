create table chart_window_feature_multi_scale (
    market_symbol_id bigint not null,
    exchange varchar(30) not null,
    market_type varchar(30) not null,
    symbol varchar(40) not null,
    interval_code varchar(10) not null,
    raw_window_size integer not null,
    embedding_resolution integer not null,
    window_start_time timestamptz not null,
    window_end_time timestamptz not null,
    feature_version varchar(40) not null,
    embedding vector(384) not null,
    price_change_pct double precision,
    volatility double precision,
    avg_quote_volume numeric(38, 18),
    max_quote_volume numeric(38, 18),
    total_quote_volume numeric(38, 18),
    volume_spike_ratio double precision,
    volume_trend_slope double precision,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_chart_window_feature_multi_scale
        primary key (
            market_symbol_id,
            interval_code,
            raw_window_size,
            embedding_resolution,
            window_start_time,
            feature_version
        ),
    constraint fk_chart_window_feature_multi_scale_market_symbol_id
        foreign key (market_symbol_id) references market_symbol(id),
    constraint fk_chart_window_feature_multi_scale_interval_code
        foreign key (interval_code) references kline_interval(code),
    constraint ck_chart_window_feature_multi_scale_raw_window_size
        check (raw_window_size in (48, 72, 96, 120, 144)),
    constraint ck_chart_window_feature_multi_scale_embedding_resolution
        check (embedding_resolution = 96),
    constraint ck_chart_window_feature_multi_scale_window_time
        check (window_end_time > window_start_time)
) partition by list (interval_code);

create index idx_chart_window_feature_multi_scale_lookup
    on chart_window_feature_multi_scale (
        feature_version,
        interval_code,
        raw_window_size,
        window_start_time
    );

create index idx_chart_window_feature_multi_scale_symbol_lookup
    on chart_window_feature_multi_scale (
        market_type,
        symbol,
        interval_code,
        raw_window_size,
        window_start_time
    );

do $$
declare
    target_interval text;
    target_raw_window_size integer;
    interval_partition text;
    raw_window_partition text;
begin
    foreach target_interval in array array['1h', '4h', '1d', '3d', '1w']
    loop
        interval_partition := format(
            'chart_window_feature_multi_scale_%s',
            target_interval
        );

        execute format(
            'create table %I partition of chart_window_feature_multi_scale
                for values in (%L)
                partition by list (raw_window_size)',
            interval_partition,
            target_interval
        );

        foreach target_raw_window_size in array array[48, 72, 96, 120, 144]
        loop
            raw_window_partition := format(
                'chart_window_feature_multi_scale_%s_%s',
                target_interval,
                target_raw_window_size
            );

            execute format(
                'create table %I partition of %I for values in (%s)',
                raw_window_partition,
                interval_partition,
                target_raw_window_size
            );
            execute format(
                'create index %I on %I using hnsw (embedding vector_l2_ops)',
                'idx_' || raw_window_partition || '_embedding_hnsw',
                raw_window_partition
            );
        end loop;
    end loop;
end $$;
