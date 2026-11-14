package wcwdfu.weasel.batch.search.feature.generation

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.LocalDate
import java.time.ZoneOffset

/** Read-only comparison against vectors persisted by the original implementation.  */
@Tag("large")
@EnabledIfEnvironmentVariable(named = "WEASEL_VERIFY_BASELINE", matches = "true")
@SpringBootTest(properties = ["binance.ingestion.enabled=false", "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none"])
class ChartWindowFeatureBaselineVerificationTest {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var calculator: ChartWindowFeatureCalculator

    @Test
    fun optimizedCalculationMatchesStoredBaselineVectorsAndAllStatistics() {
        val start = LocalDate.parse(System.getenv("BENCHMARK_DAY")).atStartOfDay().toInstant(ZoneOffset.UTC)
        var verified = 0
        for (size in ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES) {
            for (interval in ChartWindowFeaturePolicy.SUPPORTED_INTERVALS) {
                val expected: MutableList<MutableMap<String, Any?>> = jdbc.queryForList(
                    """select * from %s where interval_code = ? and feature_version = 'chart-window-v1'
and window_end_time > ? and window_end_time <= ?
order by market_symbol_id, window_start_time limit 20""".format(ChartWindowFeaturePolicy.tableName(size)),
                    interval, Timestamp.from(start), Timestamp.from(start.plusSeconds(86400))
                )
                for (saved in expected) {
                    val symbolId = (saved.get("market_symbol_id") as Number).toLong()
                    val symbol = ChartWindowFeatureSymbol(
                        symbolId, saved.get("exchange") as String?,
                        saved.get("market_type") as String?, saved.get("symbol") as String?
                    )
                    val candles = jdbc.query<ChartWindowFeatureCandle>(
                        """select open_time,close_time,open_price,high_price,low_price,close_price,quote_asset_volume
from kline_candle where market_symbol_id=? and interval_code=?
  and open_time >= ? and open_time <= ? and is_complete=true order by open_time""", RowMapper { rs: ResultSet?, n: Int ->
                            ChartWindowFeatureCandle(
                                rs!!.getTimestamp(1).toInstant(),
                                rs.getTimestamp(2).toInstant(),
                                rs.getBigDecimal(3),
                                rs.getBigDecimal(4),
                                rs.getBigDecimal(5),
                                rs.getBigDecimal(6),
                                rs.getBigDecimal(7)
                            )
                        },
                        symbolId, interval, saved.get("window_start_time"), saved.get("window_end_time")
                    )
                    val actual = calculator.calculate(symbol, interval, size, "chart-window-v1", candles)
                    Assertions.assertThat(vector(actual.embeddingLiteral!!))
                        .isEqualTo(vector(saved.get("embedding").toString()))
                    Assertions.assertThat(actual.priceChangePct)
                        .isEqualTo((saved.get("price_change_pct") as Number).toDouble())
                    Assertions.assertThat(actual.volatility).isEqualTo((saved.get("volatility") as Number).toDouble())
                    Assertions.assertThat(actual.volumeSpikeRatio)
                        .isEqualTo((saved.get("volume_spike_ratio") as Number).toDouble())
                    Assertions.assertThat(actual.volumeTrendSlope)
                        .isEqualTo((saved.get("volume_trend_slope") as Number).toDouble())
                    Assertions.assertThat(actual.avgQuoteVolume)
                        .isEqualByComparingTo(saved.get("avg_quote_volume") as BigDecimal?)
                    Assertions.assertThat(actual.maxQuoteVolume)
                        .isEqualByComparingTo(saved.get("max_quote_volume") as BigDecimal?)
                    Assertions.assertThat(actual.totalQuoteVolume)
                        .isEqualByComparingTo(saved.get("total_quote_volume") as BigDecimal?)
                    verified++
                }
            }
        }
        Assertions.assertThat(verified).isGreaterThan(100)
        println("BASELINE_FEATURES_VERIFIED=" + verified)
    }

    private fun vector(value: String): FloatArray {
        val parts: Array<String?> =
            value.substring(1, value.length - 1).split(",".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
        val result = FloatArray(parts.size)
        for (i in parts.indices) result[i] = parts[i]!!.toFloat()
        return result
    }
}
