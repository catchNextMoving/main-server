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
class ChartWindowFeatureWriter {

    private final JdbcTemplate jdbcTemplate;

    ChartWindowFeatureWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    boolean containsExactly(
        int windowSize,
        long marketSymbolId,
        String interval,
        String featureVersion,
        ChartWindowFeatureTargetRange targetRange,
        List<ChartWindowFeatureRow> expectedRows
    ) {
        List<WindowKey> existingKeys = jdbcTemplate.query(
            selectWindowKeysSql(windowSize, targetRange.includeLeadingOverlap()),
            (rs, rowNum) -> new WindowKey(
                rs.getTimestamp("window_start_time").toInstant(),
                rs.getTimestamp("window_end_time").toInstant()
            ),
            marketSymbolId,
            interval,
            featureVersion,
            Timestamp.from(targetRange.startTime()),
            Timestamp.from(targetRange.endTime()),
            Timestamp.from(targetRange.requestEndTime())
        );
        if (existingKeys.size() != expectedRows.size()) {
            return false;
        }
        for (int index = 0; index < existingKeys.size(); index++) {
            WindowKey existingKey = existingKeys.get(index);
            ChartWindowFeatureRow expectedRow = expectedRows.get(index);
            if (!existingKey.startTime().equals(expectedRow.windowStartTime())
                || !existingKey.endTime().equals(expectedRow.windowEndTime())) {
                return false;
            }
        }
        return true;
    }

    @Transactional
    int replaceAll(
        int windowSize,
        long marketSymbolId,
        String interval,
        String featureVersion,
        ChartWindowFeatureTargetRange targetRange,
        List<ChartWindowFeatureRow> rows
    ) {
        int deletedRows = jdbcTemplate.update(
            deleteRangeSql(windowSize, targetRange.includeLeadingOverlap()),
            marketSymbolId,
            interval,
            featureVersion,
            Timestamp.from(targetRange.startTime()),
            Timestamp.from(targetRange.endTime()),
            Timestamp.from(targetRange.requestEndTime())
        );
        return deletedRows + writeAll(windowSize, rows);
    }

    private int writeAll(int windowSize, List<ChartWindowFeatureRow> rows) {
        if (rows.isEmpty()) {
            return 0;
        }

        int[] results = jdbcTemplate.batchUpdate("""
            insert into %s (
                market_symbol_id,
                exchange,
                market_type,
                symbol,
                interval_code,
                window_size,
                window_start_time,
                window_end_time,
                feature_version,
                embedding,
                price_change_pct,
                volatility,
                avg_quote_volume,
                max_quote_volume,
                total_quote_volume,
                volume_spike_ratio,
                volume_trend_slope,
                created_at,
                updated_at
            ) values (
                ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?, ?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp
            )
            on conflict (market_symbol_id, interval_code, window_start_time, feature_version)
            do update set
                exchange = excluded.exchange,
                market_type = excluded.market_type,
                symbol = excluded.symbol,
                window_size = excluded.window_size,
                window_end_time = excluded.window_end_time,
                embedding = excluded.embedding,
                price_change_pct = excluded.price_change_pct,
                volatility = excluded.volatility,
                avg_quote_volume = excluded.avg_quote_volume,
                max_quote_volume = excluded.max_quote_volume,
                total_quote_volume = excluded.total_quote_volume,
                volume_spike_ratio = excluded.volume_spike_ratio,
                volume_trend_slope = excluded.volume_trend_slope,
                updated_at = current_timestamp
            """.formatted(ChartWindowFeaturePolicy.tableName(windowSize)), new BatchPreparedStatementSetter() {

            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ChartWindowFeatureRow row = rows.get(i);
                ps.setLong(1, row.marketSymbolId());
                ps.setString(2, row.exchange());
                ps.setString(3, row.marketType());
                ps.setString(4, row.symbol());
                ps.setString(5, row.interval());
                ps.setInt(6, row.windowSize());
                ps.setTimestamp(7, Timestamp.from(row.windowStartTime()));
                ps.setTimestamp(8, Timestamp.from(row.windowEndTime()));
                ps.setString(9, row.featureVersion());
                ps.setString(10, row.embeddingLiteral());
                ps.setDouble(11, row.priceChangePct());
                ps.setDouble(12, row.volatility());
                ps.setBigDecimal(13, row.avgQuoteVolume());
                ps.setBigDecimal(14, row.maxQuoteVolume());
                ps.setBigDecimal(15, row.totalQuoteVolume());
                ps.setDouble(16, row.volumeSpikeRatio());
                ps.setDouble(17, row.volumeTrendSlope());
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

    private String selectWindowKeysSql(int windowSize, boolean includeLeadingOverlap) {
        return """
            select window_start_time, window_end_time
            from %s
            where market_symbol_id = ?
              and interval_code = ?
              and feature_version = ?
              and %s
            order by window_start_time
            """.formatted(
            ChartWindowFeaturePolicy.tableName(windowSize),
            rangePredicate(includeLeadingOverlap)
        );
    }

    private String deleteRangeSql(int windowSize, boolean includeLeadingOverlap) {
        return """
            delete from %s
            where market_symbol_id = ?
              and interval_code = ?
              and feature_version = ?
              and %s
            """.formatted(
            ChartWindowFeaturePolicy.tableName(windowSize),
            rangePredicate(includeLeadingOverlap)
        );
    }

    private String rangePredicate(boolean includeLeadingOverlap) {
        if (includeLeadingOverlap) {
            return "window_end_time > ? and window_start_time < ? and window_end_time <= ?";
        }
        return "window_start_time >= ? and window_start_time < ? and window_end_time <= ?";
    }

    private record WindowKey(Instant startTime, Instant endTime) {
    }
}
