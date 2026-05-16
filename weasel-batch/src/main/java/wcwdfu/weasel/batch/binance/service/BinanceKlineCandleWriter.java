package wcwdfu.weasel.batch.binance.service;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinanceKlineCandleWriter {

    private final JdbcTemplate jdbcTemplate;

    public BinanceKlineCandleWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public int upsertAll(
        Exchange exchange,
        MarketType marketType,
        String symbol,
        String interval,
        Long sourceFileId,
        List<ParsedKlineCandle> candles
    ) {
        if (candles.isEmpty()) {
            return 0;
        }

        int[] results = jdbcTemplate.batchUpdate("""
            insert into kline_candle (
                exchange,
                market_type,
                symbol,
                interval_code,
                open_time,
                close_time,
                source_open_time,
                source_close_time,
                source_time_unit,
                open_price,
                high_price,
                low_price,
                close_price,
                volume,
                quote_asset_volume,
                trade_count,
                taker_buy_base_volume,
                taker_buy_quote_volume,
                source_file_id,
                created_at,
                updated_at
            ) values (
                ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp
            )
            on conflict (exchange, market_type, symbol, interval_code, open_time)
            do update set
                close_time = excluded.close_time,
                source_open_time = excluded.source_open_time,
                source_close_time = excluded.source_close_time,
                source_time_unit = excluded.source_time_unit,
                open_price = excluded.open_price,
                high_price = excluded.high_price,
                low_price = excluded.low_price,
                close_price = excluded.close_price,
                volume = excluded.volume,
                quote_asset_volume = excluded.quote_asset_volume,
                trade_count = excluded.trade_count,
                taker_buy_base_volume = excluded.taker_buy_base_volume,
                taker_buy_quote_volume = excluded.taker_buy_quote_volume,
                source_file_id = excluded.source_file_id,
                updated_at = current_timestamp
            """, new BatchPreparedStatementSetter() {

            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ParsedKlineCandle candle = candles.get(i);
                ps.setString(1, exchange.name());
                ps.setString(2, marketType.name());
                ps.setString(3, symbol);
                ps.setString(4, interval);
                ps.setTimestamp(5, Timestamp.from(candle.openTime()));
                ps.setTimestamp(6, Timestamp.from(candle.closeTime()));
                ps.setLong(7, candle.sourceOpenTime());
                ps.setLong(8, candle.sourceCloseTime());
                ps.setString(9, candle.sourceTimeUnit().name());
                ps.setBigDecimal(10, candle.openPrice());
                ps.setBigDecimal(11, candle.highPrice());
                ps.setBigDecimal(12, candle.lowPrice());
                ps.setBigDecimal(13, candle.closePrice());
                ps.setBigDecimal(14, candle.volume());
                ps.setBigDecimal(15, candle.quoteAssetVolume());
                ps.setObject(16, candle.tradeCount());
                ps.setBigDecimal(17, candle.takerBuyBaseVolume());
                ps.setBigDecimal(18, candle.takerBuyQuoteVolume());
                ps.setObject(19, sourceFileId);
            }

            @Override
            public int getBatchSize() {
                return candles.size();
            }
        });

        int affectedRows = 0;
        for (int result : results) {
            if (result > 0) {
                affectedRows += result;
            }
        }
        return affectedRows;
    }
}
