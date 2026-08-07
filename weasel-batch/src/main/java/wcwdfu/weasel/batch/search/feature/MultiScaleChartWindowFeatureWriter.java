package wcwdfu.weasel.batch.search.feature;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class MultiScaleChartWindowFeatureWriter {

    private final JdbcTemplate jdbcTemplate;

    MultiScaleChartWindowFeatureWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    int insertAll(List<MultiScaleChartWindowFeatureRow> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        int[] results = jdbcTemplate.batchUpdate("""
            insert into chart_window_feature_multi_scale (
                market_symbol_id, exchange, market_type, symbol, interval_code,
                raw_window_size, embedding_resolution, window_start_time, window_end_time,
                feature_version, embedding, price_change_pct, volatility,
                avg_quote_volume, max_quote_volume, total_quote_volume,
                volume_spike_ratio, volume_trend_slope, created_at, updated_at
            ) values (
                ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?, ?, ?, ?, ?, ?, ?,
                current_timestamp, current_timestamp
            )
            on conflict (
                market_symbol_id, interval_code, raw_window_size,
                embedding_resolution, window_start_time, feature_version
            ) do nothing
            """, new BatchPreparedStatementSetter() {

            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                MultiScaleChartWindowFeatureRow row = rows.get(i);
                ps.setLong(1, row.marketSymbolId());
                ps.setString(2, row.exchange());
                ps.setString(3, row.marketType());
                ps.setString(4, row.symbol());
                ps.setString(5, row.interval());
                ps.setInt(6, row.rawWindowSize());
                ps.setInt(7, row.embeddingResolution());
                ps.setTimestamp(8, Timestamp.from(row.windowStartTime()));
                ps.setTimestamp(9, Timestamp.from(row.windowEndTime()));
                ps.setString(10, row.featureVersion());
                ps.setString(11, row.embeddingLiteral());
                ps.setDouble(12, row.priceChangePct());
                ps.setDouble(13, row.volatility());
                ps.setBigDecimal(14, row.avgQuoteVolume());
                ps.setBigDecimal(15, row.maxQuoteVolume());
                ps.setBigDecimal(16, row.totalQuoteVolume());
                ps.setDouble(17, row.volumeSpikeRatio());
                ps.setDouble(18, row.volumeTrendSlope());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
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

    int countExisting(
        long marketSymbolId,
        String interval,
        int rawWindowSize,
        int embeddingResolution,
        String featureVersion,
        Instant startTime,
        Instant endTime
    ) {
        Integer count = jdbcTemplate.queryForObject("""
            select count(*)
            from chart_window_feature_multi_scale
            where market_symbol_id = ?
              and interval_code = ?
              and raw_window_size = ?
              and embedding_resolution = ?
              and feature_version = ?
              and window_end_time > ?
              and window_start_time < ?
            """,
            Integer.class,
            marketSymbolId,
            interval,
            rawWindowSize,
            embeddingResolution,
            featureVersion,
            Timestamp.from(startTime),
            Timestamp.from(endTime)
        );
        return count == null ? 0 : count;
    }
}
