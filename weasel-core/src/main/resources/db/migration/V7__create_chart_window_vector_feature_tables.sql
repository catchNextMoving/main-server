create extension if not exists vector;

create table chart_window_feature_12 (
    market_symbol_id bigint not null,
    exchange varchar(30) not null,
    market_type varchar(30) not null,
    symbol varchar(40) not null,
    interval_code varchar(10) not null,
    window_size integer not null,
    window_start_time timestamptz not null,
    window_end_time timestamptz not null,
    feature_version varchar(40) not null,
    embedding vector(48) not null,
    price_change_pct double precision,
    volatility double precision,
    avg_quote_volume numeric(38, 18),
    max_quote_volume numeric(38, 18),
    total_quote_volume numeric(38, 18),
    volume_spike_ratio double precision,
    volume_trend_slope double precision,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_chart_window_feature_12
        primary key (market_symbol_id, interval_code, window_start_time, feature_version),
    constraint fk_chart_window_feature_12_market_symbol_id
        foreign key (market_symbol_id) references market_symbol(id),
    constraint fk_chart_window_feature_12_interval_code
        foreign key (interval_code) references kline_interval(code),
    constraint ck_chart_window_feature_12_window_size
        check (window_size = 12),
    constraint ck_chart_window_feature_12_window_time
        check (window_end_time > window_start_time)
) partition by list (interval_code);

create table chart_window_feature_12_1h partition of chart_window_feature_12 for values in ('1h');
create table chart_window_feature_12_4h partition of chart_window_feature_12 for values in ('4h');
create table chart_window_feature_12_1d partition of chart_window_feature_12 for values in ('1d');
create table chart_window_feature_12_3d partition of chart_window_feature_12 for values in ('3d');
create table chart_window_feature_12_1w partition of chart_window_feature_12 for values in ('1w');

create index idx_chart_window_feature_12_lookup
    on chart_window_feature_12 (feature_version, interval_code, window_start_time);

create index idx_chart_window_feature_12_symbol_lookup
    on chart_window_feature_12 (market_type, symbol, interval_code, window_start_time);

create index idx_chart_window_feature_12_1h_embedding_hnsw
    on chart_window_feature_12_1h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_12_4h_embedding_hnsw
    on chart_window_feature_12_4h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_12_1d_embedding_hnsw
    on chart_window_feature_12_1d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_12_3d_embedding_hnsw
    on chart_window_feature_12_3d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_12_1w_embedding_hnsw
    on chart_window_feature_12_1w using hnsw (embedding vector_l2_ops);

create table chart_window_feature_24 (
    market_symbol_id bigint not null,
    exchange varchar(30) not null,
    market_type varchar(30) not null,
    symbol varchar(40) not null,
    interval_code varchar(10) not null,
    window_size integer not null,
    window_start_time timestamptz not null,
    window_end_time timestamptz not null,
    feature_version varchar(40) not null,
    embedding vector(96) not null,
    price_change_pct double precision,
    volatility double precision,
    avg_quote_volume numeric(38, 18),
    max_quote_volume numeric(38, 18),
    total_quote_volume numeric(38, 18),
    volume_spike_ratio double precision,
    volume_trend_slope double precision,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_chart_window_feature_24
        primary key (market_symbol_id, interval_code, window_start_time, feature_version),
    constraint fk_chart_window_feature_24_market_symbol_id
        foreign key (market_symbol_id) references market_symbol(id),
    constraint fk_chart_window_feature_24_interval_code
        foreign key (interval_code) references kline_interval(code),
    constraint ck_chart_window_feature_24_window_size
        check (window_size = 24),
    constraint ck_chart_window_feature_24_window_time
        check (window_end_time > window_start_time)
) partition by list (interval_code);

create table chart_window_feature_24_1h partition of chart_window_feature_24 for values in ('1h');
create table chart_window_feature_24_4h partition of chart_window_feature_24 for values in ('4h');
create table chart_window_feature_24_1d partition of chart_window_feature_24 for values in ('1d');
create table chart_window_feature_24_3d partition of chart_window_feature_24 for values in ('3d');
create table chart_window_feature_24_1w partition of chart_window_feature_24 for values in ('1w');

create index idx_chart_window_feature_24_lookup
    on chart_window_feature_24 (feature_version, interval_code, window_start_time);

create index idx_chart_window_feature_24_symbol_lookup
    on chart_window_feature_24 (market_type, symbol, interval_code, window_start_time);

create index idx_chart_window_feature_24_1h_embedding_hnsw
    on chart_window_feature_24_1h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_24_4h_embedding_hnsw
    on chart_window_feature_24_4h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_24_1d_embedding_hnsw
    on chart_window_feature_24_1d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_24_3d_embedding_hnsw
    on chart_window_feature_24_3d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_24_1w_embedding_hnsw
    on chart_window_feature_24_1w using hnsw (embedding vector_l2_ops);

create table chart_window_feature_48 (
    market_symbol_id bigint not null,
    exchange varchar(30) not null,
    market_type varchar(30) not null,
    symbol varchar(40) not null,
    interval_code varchar(10) not null,
    window_size integer not null,
    window_start_time timestamptz not null,
    window_end_time timestamptz not null,
    feature_version varchar(40) not null,
    embedding vector(192) not null,
    price_change_pct double precision,
    volatility double precision,
    avg_quote_volume numeric(38, 18),
    max_quote_volume numeric(38, 18),
    total_quote_volume numeric(38, 18),
    volume_spike_ratio double precision,
    volume_trend_slope double precision,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_chart_window_feature_48
        primary key (market_symbol_id, interval_code, window_start_time, feature_version),
    constraint fk_chart_window_feature_48_market_symbol_id
        foreign key (market_symbol_id) references market_symbol(id),
    constraint fk_chart_window_feature_48_interval_code
        foreign key (interval_code) references kline_interval(code),
    constraint ck_chart_window_feature_48_window_size
        check (window_size = 48),
    constraint ck_chart_window_feature_48_window_time
        check (window_end_time > window_start_time)
) partition by list (interval_code);

create table chart_window_feature_48_1h partition of chart_window_feature_48 for values in ('1h');
create table chart_window_feature_48_4h partition of chart_window_feature_48 for values in ('4h');
create table chart_window_feature_48_1d partition of chart_window_feature_48 for values in ('1d');
create table chart_window_feature_48_3d partition of chart_window_feature_48 for values in ('3d');
create table chart_window_feature_48_1w partition of chart_window_feature_48 for values in ('1w');

create index idx_chart_window_feature_48_lookup
    on chart_window_feature_48 (feature_version, interval_code, window_start_time);

create index idx_chart_window_feature_48_symbol_lookup
    on chart_window_feature_48 (market_type, symbol, interval_code, window_start_time);

create index idx_chart_window_feature_48_1h_embedding_hnsw
    on chart_window_feature_48_1h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_48_4h_embedding_hnsw
    on chart_window_feature_48_4h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_48_1d_embedding_hnsw
    on chart_window_feature_48_1d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_48_3d_embedding_hnsw
    on chart_window_feature_48_3d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_48_1w_embedding_hnsw
    on chart_window_feature_48_1w using hnsw (embedding vector_l2_ops);

create table chart_window_feature_96 (
    market_symbol_id bigint not null,
    exchange varchar(30) not null,
    market_type varchar(30) not null,
    symbol varchar(40) not null,
    interval_code varchar(10) not null,
    window_size integer not null,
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
    constraint pk_chart_window_feature_96
        primary key (market_symbol_id, interval_code, window_start_time, feature_version),
    constraint fk_chart_window_feature_96_market_symbol_id
        foreign key (market_symbol_id) references market_symbol(id),
    constraint fk_chart_window_feature_96_interval_code
        foreign key (interval_code) references kline_interval(code),
    constraint ck_chart_window_feature_96_window_size
        check (window_size = 96),
    constraint ck_chart_window_feature_96_window_time
        check (window_end_time > window_start_time)
) partition by list (interval_code);

create table chart_window_feature_96_1h partition of chart_window_feature_96 for values in ('1h');
create table chart_window_feature_96_4h partition of chart_window_feature_96 for values in ('4h');
create table chart_window_feature_96_1d partition of chart_window_feature_96 for values in ('1d');
create table chart_window_feature_96_3d partition of chart_window_feature_96 for values in ('3d');
create table chart_window_feature_96_1w partition of chart_window_feature_96 for values in ('1w');

create index idx_chart_window_feature_96_lookup
    on chart_window_feature_96 (feature_version, interval_code, window_start_time);

create index idx_chart_window_feature_96_symbol_lookup
    on chart_window_feature_96 (market_type, symbol, interval_code, window_start_time);

create index idx_chart_window_feature_96_1h_embedding_hnsw
    on chart_window_feature_96_1h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_96_4h_embedding_hnsw
    on chart_window_feature_96_4h using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_96_1d_embedding_hnsw
    on chart_window_feature_96_1d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_96_3d_embedding_hnsw
    on chart_window_feature_96_3d using hnsw (embedding vector_l2_ops);
create index idx_chart_window_feature_96_1w_embedding_hnsw
    on chart_window_feature_96_1w using hnsw (embedding vector_l2_ops);
