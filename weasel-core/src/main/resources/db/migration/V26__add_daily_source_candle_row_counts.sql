alter table daily_market_data_run
    add column source_candle_row_count bigint not null default 0;

alter table daily_market_data_symbol_run
    add column source_candle_row_count bigint not null default 0;

alter table daily_market_data_run
    add constraint ck_daily_market_data_run_source_candle_rows
        check (source_candle_row_count >= 0);

alter table daily_market_data_symbol_run
    add constraint ck_daily_market_data_symbol_run_source_candle_rows
        check (source_candle_row_count >= 0);
