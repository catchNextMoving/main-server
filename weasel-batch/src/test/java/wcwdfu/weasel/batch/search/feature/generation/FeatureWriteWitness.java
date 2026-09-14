package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/** Benchmark-only full-row witness: calculated inputs must equal every persisted vector and statistic. */
public final class FeatureWriteWitness {
    private static final ConcurrentHashMap<Key, ChartWindowFeatureRow> ROWS = new ConcurrentHashMap<>();
    private FeatureWriteWitness() { }

    public static void clear() { ROWS.clear(); }

    public static void capture(int size, List<?> rows) {
        for (Object value : rows) {
            var row = (ChartWindowFeatureRow) value;
            var key = new Key(size, row.marketSymbolId(), row.interval(), row.windowStartTime(), row.featureVersion());
            var previous = ROWS.putIfAbsent(key, row);
            if (previous != null && !previous.equals(row)) throw new IllegalStateException("Conflicting calculated feature rows");
        }
    }

    public static long assertPersisted(JdbcTemplate jdbc, Instant start, Instant end) {
        long expectedCount = ROWS.size();
        long[] verified = {0};
        for (int size : ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES) {
            jdbc.query("select * from " + ChartWindowFeaturePolicy.tableName(size)
                + " where window_end_time > ? and window_end_time <= ? and feature_version='chart-window-v1'",
                (RowCallbackHandler) rs -> {
                    var key = new Key(size, rs.getLong("market_symbol_id"), rs.getString("interval_code"),
                        rs.getTimestamp("window_start_time").toInstant(), rs.getString("feature_version"));
                    var expected = ROWS.remove(key);
                    assertThat(expected).as("Persisted feature %s", key).isNotNull();
                    assertThat(rs.getString("exchange")).isEqualTo(expected.exchange());
                    assertThat(rs.getString("market_type")).isEqualTo(expected.marketType());
                    assertThat(rs.getString("symbol")).isEqualTo(expected.symbol());
                    assertThat(rs.getInt("window_size")).isEqualTo(expected.windowSize());
                    assertThat(rs.getTimestamp("window_end_time").toInstant()).isEqualTo(expected.windowEndTime());
                    assertThat(vector(rs.getString("embedding"))).isEqualTo(vector(expected.embeddingLiteral()));
                    assertThat(rs.getDouble("price_change_pct")).isEqualTo(expected.priceChangePct());
                    assertThat(rs.getDouble("volatility")).isEqualTo(expected.volatility());
                    assertThat(rs.getDouble("volume_spike_ratio")).isEqualTo(expected.volumeSpikeRatio());
                    assertThat(rs.getDouble("volume_trend_slope")).isEqualTo(expected.volumeTrendSlope());
                    assertThat(rs.getBigDecimal("avg_quote_volume")).isEqualByComparingTo(expected.avgQuoteVolume());
                    assertThat(rs.getBigDecimal("max_quote_volume")).isEqualByComparingTo(expected.maxQuoteVolume());
                    assertThat(rs.getBigDecimal("total_quote_volume")).isEqualByComparingTo(expected.totalQuoteVolume());
                    verified[0]++;
                }, Timestamp.from(start), Timestamp.from(end));
        }
        assertThat(ROWS).as("Calculated features missing from DB").isEmpty();
        assertThat(verified[0]).isEqualTo(expectedCount).isPositive();
        return verified[0];
    }

    private static float[] vector(String text) {
        String[] values = text.substring(1, text.length() - 1).split(",");
        float[] result = new float[values.length];
        for (int i = 0; i < values.length; i++) result[i] = Float.parseFloat(values[i]);
        return result;
    }

    private record Key(int size, long symbolId, String interval, Instant start, String version) { }
}
