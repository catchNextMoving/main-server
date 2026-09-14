package wcwdfu.weasel.batch.binance.ingestion.persistence;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle;
import wcwdfu.weasel.batch.jdbc.JdbcBatchResults;

@Component
@RequiredArgsConstructor
public class BinanceKlineCandleWriter {

    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public int upsertAll(
        Long marketSymbolId,
        String interval,
        Long sourceFileId,
        List<ParsedKlineCandle> candles
    ) {
        if (candles.isEmpty()) {
            return 0;
        }

        int[] results = jdbcTemplate.batchUpdate("""
            insert into kline_candle (
                market_symbol_id,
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
                ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp
            )
            on conflict (market_symbol_id, interval_code, open_time)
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
                ps.setLong(1, marketSymbolId);
                ps.setString(2, interval);
                ps.setTimestamp(3, Timestamp.from(candle.openTime()));
                ps.setTimestamp(4, Timestamp.from(candle.closeTime()));
                ps.setLong(5, candle.sourceOpenTime());
                ps.setLong(6, candle.sourceCloseTime());
                ps.setString(7, candle.sourceTimeUnit().name());
                ps.setBigDecimal(8, candle.openPrice());
                ps.setBigDecimal(9, candle.highPrice());
                ps.setBigDecimal(10, candle.lowPrice());
                ps.setBigDecimal(11, candle.closePrice());
                ps.setBigDecimal(12, candle.volume());
                ps.setBigDecimal(13, candle.quoteAssetVolume());
                ps.setObject(14, candle.tradeCount());
                ps.setBigDecimal(15, candle.takerBuyBaseVolume());
                ps.setBigDecimal(16, candle.takerBuyQuoteVolume());
                ps.setObject(17, sourceFileId);
            }

            @Override
            public int getBatchSize() {
                return candles.size();
            }
        });

        return JdbcBatchResults.countSingleRowUpserts(results);
    }

    public int countBySourceFileId(Long sourceFileId, Instant periodStart, Instant periodEnd) {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from kline_candle where source_file_id = ? and open_time >= ? and open_time < ?",
            Integer.class,
            sourceFileId,
            Timestamp.from(periodStart),
            Timestamp.from(periodEnd)
        );
        return count == null ? 0 : count;
    }
}
