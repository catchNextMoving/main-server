alter table market_symbol
    add column listing_id varchar(160);

alter table market_symbol
    add column display_name varchar(160);

alter table market_symbol
    add column asset_class varchar(40);

alter table market_symbol
    add column instrument_type varchar(60);

alter table market_symbol
    add column product_form varchar(30);

alter table market_symbol
    add column data_provider varchar(60);

alter table market_symbol
    add column currency varchar(20);

update market_symbol
set listing_id = case market_type
        when 'SPOT' then 'binance-spot-' || lower(symbol)
        when 'USD_M_FUTURES' then 'binance-perp-' || lower(symbol)
        when 'COIN_M_FUTURES' then 'binance-coinm-perp-' || lower(symbol)
    end,
    display_name = symbol,
    asset_class = 'crypto',
    instrument_type = case market_type
        when 'SPOT' then 'spot_pair'
        when 'USD_M_FUTURES' then 'perpetual_future'
        when 'COIN_M_FUTURES' then 'futures_contract'
    end,
    product_form = case market_type
        when 'SPOT' then 'cash'
        when 'USD_M_FUTURES' then 'derivative'
        when 'COIN_M_FUTURES' then 'derivative'
    end,
    data_provider = 'binance',
    currency = quote_asset;

alter table market_symbol
    alter column listing_id set not null,
    alter column display_name set not null,
    alter column asset_class set not null,
    alter column instrument_type set not null,
    alter column product_form set not null;

alter table market_symbol
    add constraint uk_market_symbol_listing_id unique (listing_id);

alter table market_symbol
    drop constraint if exists ck_market_symbol_exchange;

alter table market_symbol
    drop constraint if exists ck_market_symbol_market_type;

alter table chart_search_request
    add column product_form_scope varchar(30) not null default 'ANY';

alter table chart_search_request
    add constraint ck_chart_search_request_product_form_scope
        check (product_form_scope in ('ANY', 'SAME_PRODUCT_FORM'));
