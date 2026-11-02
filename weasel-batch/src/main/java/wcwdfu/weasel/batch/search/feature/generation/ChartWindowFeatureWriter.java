package wcwdfu.weasel.batch.search.feature.generation;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.jdbc.JdbcBatchResults;

@Component
@RequiredArgsConstructor
class ChartWindowFeatureWriter {

    private final JdbcTemplate jdbcTemplate;

    RangeState inspectRange(
        int windowSize,
        long marketSymbolId,
        String interval,
        String featureVersion,
        ChartWindowFeatureTargetRange targetRange,
        List<ChartWindowFeatureKey> expectedKeys
    ) {
        List<ChartWindowFeatureKey> existingKeys = jdbcTemplate.query(
            selectWindowKeysSql(windowSize, targetRange.includeLeadingOverlap()),
            (rs, rowNum) -> new ChartWindowFeatureKey(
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
        return new RangeState(existingKeys.equals(expectedKeys), existingKeys.isEmpty());
    }

    record RangeState(boolean matches, boolean empty) { }

    @Transactional
    int replaceAll(
        int windowSize,
        long marketSymbolId,
        String interval,
        String featureVersion,
        ChartWindowFeatureTargetRange targetRange,
        List<ChartWindowFeatureRow> rows
    ) {
        return deleteRange(windowSize, marketSymbolId, interval, featureVersion, targetRange) + writeAll(windowSize, rows);
    }

    int deleteRange(int windowSize, long marketSymbolId, String interval, String featureVersion,
        ChartWindowFeatureTargetRange targetRange) {
        Object[] arguments = {
            marketSymbolId,
            interval,
            featureVersion,
            Timestamp.from(targetRange.startTime()),
            Timestamp.from(targetRange.endTime()),
            Timestamp.from(targetRange.requestEndTime())
        };
        // Lock fixed rows before sidecars, matching operator backfill's source-row locks.
        int deleted = jdbcTemplate.update(
            deleteRangeSql(ChartWindowFeaturePolicy.tableName(windowSize), targetRange.includeLeadingOverlap()),
            arguments
        );
        if (ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.contains(windowSize)) {
            jdbcTemplate.update(deleteRangeSql(sidecarTableName(windowSize), targetRange.includeLeadingOverlap()), arguments);
        }
        return deleted;
    }

    int writeAll(int windowSize, List<ChartWindowFeatureRow> rows) {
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

        writeSidecar(windowSize, rows);

        return JdbcBatchResults.countSingleRowUpserts(results);
    }

    private void writeSidecar(int windowSize, List<ChartWindowFeatureRow> rows) {
        if (!ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.contains(windowSize)) return;
        jdbcTemplate.batchUpdate("""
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
                price_embedding,
                source_created_at,
                source_updated_at,
                updated_at
            ) values (
                ?, ?, ?, ?, ?, ?, ?, ?, ?, chart_window_price_embedding_v2(?::vector),
                current_timestamp, current_timestamp, current_timestamp
            )
            on conflict (market_symbol_id, interval_code, window_start_time, feature_version)
            do update set
                exchange = excluded.exchange,
                market_type = excluded.market_type,
                symbol = excluded.symbol,
                window_size = excluded.window_size,
                window_end_time = excluded.window_end_time,
                price_embedding = excluded.price_embedding,
                source_updated_at = current_timestamp,
                updated_at = current_timestamp
            """.formatted(sidecarTableName(windowSize)), new BatchPreparedStatementSetter() {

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
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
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

    private String deleteRangeSql(String tableName, boolean includeLeadingOverlap) {
        return """
            delete from %s
            where market_symbol_id = ?
              and interval_code = ?
              and feature_version = ?
              and %s
            """.formatted(
            tableName,
            rangePredicate(includeLeadingOverlap)
        );
    }

    private String sidecarTableName(int windowSize) {
        if (!ChartWindowFeaturePolicy.SUPPORTED_WINDOW_SIZES.contains(windowSize)) {
            throw new IllegalArgumentException("Unsupported window size: " + windowSize);
        }
        return "chart_window_price_feature_v2_" + windowSize;
    }

    private String rangePredicate(boolean includeLeadingOverlap) {
        if (includeLeadingOverlap) {
            return "window_end_time > ? and window_start_time < ? and window_end_time <= ?";
        }
        return "window_start_time >= ? and window_start_time < ? and window_end_time <= ?";
    }

}
