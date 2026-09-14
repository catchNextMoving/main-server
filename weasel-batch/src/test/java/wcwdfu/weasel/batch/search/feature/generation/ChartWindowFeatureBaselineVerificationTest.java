package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Read-only comparison against vectors persisted by the original implementation. */
@Tag("large")
@EnabledIfEnvironmentVariable(named = "WEASEL_VERIFY_BASELINE", matches = "true")
@SpringBootTest(properties = {"binance.ingestion.enabled=false", "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none"})
class ChartWindowFeatureBaselineVerificationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ChartWindowFeatureCalculator calculator;

    @Test
    void optimizedCalculationMatchesStoredBaselineVectorsAndAllStatistics() {
        Instant start = LocalDate.parse(System.getenv("BENCHMARK_DAY")).atStartOfDay().toInstant(ZoneOffset.UTC);
        int verified = 0;
        for (int size : ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES) {
            for (String interval : ChartWindowFeaturePolicy.SUPPORTED_INTERVALS) {
                List<Map<String, Object>> expected = jdbc.queryForList("""
                    select * from %s where interval_code = ? and feature_version = 'chart-window-v1'
                    and window_end_time > ? and window_end_time <= ?
                    order by market_symbol_id, window_start_time limit 20
                    """.formatted(ChartWindowFeaturePolicy.tableName(size)),
                    interval, Timestamp.from(start), Timestamp.from(start.plusSeconds(86400)));
                for (Map<String, Object> saved : expected) {
                    long symbolId = ((Number) saved.get("market_symbol_id")).longValue();
                    var symbol = new ChartWindowFeatureSymbol(symbolId, (String) saved.get("exchange"),
                        (String) saved.get("market_type"), (String) saved.get("symbol"));
                    var candles = jdbc.query("""
                        select open_time,close_time,open_price,high_price,low_price,close_price,quote_asset_volume
                        from kline_candle where market_symbol_id=? and interval_code=?
                          and open_time >= ? and open_time <= ? and is_complete=true order by open_time
                        """, (rs, n) -> new ChartWindowFeatureCandle(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant(),
                            rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7)),
                        symbolId, interval, saved.get("window_start_time"), saved.get("window_end_time"));
                    var actual = calculator.calculate(symbol, interval, size, "chart-window-v1", candles);
                    assertThat(vector(actual.embeddingLiteral())).isEqualTo(vector(saved.get("embedding").toString()));
                    assertThat(actual.priceChangePct()).isEqualTo(((Number) saved.get("price_change_pct")).doubleValue());
                    assertThat(actual.volatility()).isEqualTo(((Number) saved.get("volatility")).doubleValue());
                    assertThat(actual.volumeSpikeRatio()).isEqualTo(((Number) saved.get("volume_spike_ratio")).doubleValue());
                    assertThat(actual.volumeTrendSlope()).isEqualTo(((Number) saved.get("volume_trend_slope")).doubleValue());
                    assertThat(actual.avgQuoteVolume()).isEqualByComparingTo((BigDecimal) saved.get("avg_quote_volume"));
                    assertThat(actual.maxQuoteVolume()).isEqualByComparingTo((BigDecimal) saved.get("max_quote_volume"));
                    assertThat(actual.totalQuoteVolume()).isEqualByComparingTo((BigDecimal) saved.get("total_quote_volume"));
                    verified++;
                }
            }
        }
        assertThat(verified).isGreaterThan(100);
        System.out.println("BASELINE_FEATURES_VERIFIED=" + verified);
    }

    private float[] vector(String value) {
        String[] parts = value.substring(1, value.length() - 1).split(",");
        float[] result = new float[parts.length];
        for (int i = 0; i < parts.length; i++) result[i] = Float.parseFloat(parts[i]);
        return result;
    }
}
