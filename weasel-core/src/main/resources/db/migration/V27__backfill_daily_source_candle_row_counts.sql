update daily_market_data_symbol_run symbol_run
set source_candle_row_count = imported_rows.source_candle_row_count
from (
    select
        expected_file.symbol_run_id,
        sum(data_file.imported_row_count)::bigint as source_candle_row_count
    from daily_market_data_expected_file expected_file
    join market_data_file data_file
      on data_file.id = expected_file.market_data_file_id
    where data_file.status = 'IMPORTED'
      and data_file.imported_row_count is not null
    group by expected_file.symbol_run_id
) imported_rows
where symbol_run.id = imported_rows.symbol_run_id;

update daily_market_data_run daily_run
set source_candle_row_count = symbol_rows.source_candle_row_count
from (
    select
        symbol_run.daily_run_id,
        sum(symbol_run.source_candle_row_count)::bigint as source_candle_row_count
    from daily_market_data_symbol_run symbol_run
    group by symbol_run.daily_run_id
) symbol_rows
where daily_run.id = symbol_rows.daily_run_id;
