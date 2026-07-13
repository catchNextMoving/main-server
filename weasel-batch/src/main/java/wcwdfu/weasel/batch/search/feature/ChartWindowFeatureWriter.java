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

    @Transactional
    int upsertAll(int windowSize, List<ChartWindowFeatureRow> rows) {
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
            """.formatted(tableName(windowSize)), new BatchPreparedStatementSetter() {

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

    int countExisting(
        int windowSize,
        long marketSymbolId,
        String interval,
        String featureVersion,
        Instant startTime,
        Instant endTime
    ) {
        Integer count = jdbcTemplate.queryForObject("""
            select count(*)
            from %s
            where market_symbol_id = ?
              and interval_code = ?
              and feature_version = ?
              and window_end_time > ?
              and window_start_time < ?
            """.formatted(tableName(windowSize)),
            Integer.class,
            marketSymbolId,
            interval,
            featureVersion,
            Timestamp.from(startTime),
            Timestamp.from(endTime)
        );
        return count == null ? 0 : count;
    }

    private String tableName(int windowSize) {
        return switch (windowSize) {
            case 12 -> "chart_window_feature_fixed_12";
            case 24 -> "chart_window_feature_fixed_24";
            case 48 -> "chart_window_feature_fixed_48";
            case 72 -> "chart_window_feature_fixed_72";
            case 96 -> "chart_window_feature_fixed_96";
            case 120 -> "chart_window_feature_fixed_120";
            case 144 -> "chart_window_feature_fixed_144";
            default -> throw new IllegalArgumentException("Unsupported window size: " + windowSize);
        };
    }
}
