do $$
declare
    window_size integer;
    interval_code text;
begin
    foreach window_size in array array[12, 24, 48, 96]
    loop
        execute format(
            'alter table if exists chart_window_feature_%1$s rename to chart_window_feature_fixed_%1$s',
            window_size
        );

        execute format(
            'alter table if exists chart_window_feature_fixed_%1$s rename constraint pk_chart_window_feature_%1$s to pk_chart_window_feature_fixed_%1$s',
            window_size
        );
        execute format(
            'alter table if exists chart_window_feature_fixed_%1$s rename constraint fk_chart_window_feature_%1$s_market_symbol_id to fk_chart_window_feature_fixed_%1$s_market_symbol_id',
            window_size
        );
        execute format(
            'alter table if exists chart_window_feature_fixed_%1$s rename constraint fk_chart_window_feature_%1$s_interval_code to fk_chart_window_feature_fixed_%1$s_interval_code',
            window_size
        );
        execute format(
            'alter table if exists chart_window_feature_fixed_%1$s rename constraint ck_chart_window_feature_%1$s_window_size to ck_chart_window_feature_fixed_%1$s_window_size',
            window_size
        );
        execute format(
            'alter table if exists chart_window_feature_fixed_%1$s rename constraint ck_chart_window_feature_%1$s_window_time to ck_chart_window_feature_fixed_%1$s_window_time',
            window_size
        );

        foreach interval_code in array array['1h', '4h', '1d', '3d', '1w']
        loop
            execute format(
                'alter table if exists chart_window_feature_%1$s_%2$s rename to chart_window_feature_fixed_%1$s_%2$s',
                window_size,
                interval_code
            );
        end loop;

        execute format(
            'alter index if exists idx_chart_window_feature_%1$s_lookup rename to idx_chart_window_feature_fixed_%1$s_lookup',
            window_size
        );
        execute format(
            'alter index if exists idx_chart_window_feature_%1$s_symbol_lookup rename to idx_chart_window_feature_fixed_%1$s_symbol_lookup',
            window_size
        );

        foreach interval_code in array array['1h', '4h', '1d', '3d', '1w']
        loop
            execute format(
                'alter index if exists idx_chart_window_feature_%1$s_%2$s_embedding_hnsw rename to idx_chart_window_feature_fixed_%1$s_%2$s_embedding_hnsw',
                window_size,
                interval_code
            );
        end loop;
    end loop;
end $$;
