package wcwdfu.weasel.batch.search.feature.generation

import org.assertj.core.api.Assertions
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** Benchmark-only full-row witness: calculated inputs must equal every persisted vector and statistic.  */
object FeatureWriteWitness {
    private val ROWS = ConcurrentHashMap<Key, ChartWindowFeatureRow>()
    fun clear() { ROWS.clear() }

    fun capture(size: Int, rows: MutableList<*>) {
        for (value in rows) {
            val row = value as ChartWindowFeatureRow
            val key = Key(size, row.marketSymbolId, row.interval, row.windowStartTime, row.featureVersion)
            val previous = ROWS.putIfAbsent(key, row)
            check(!(previous != null && previous != row)) { "Conflicting calculated feature rows" }
        }
    }

    fun assertPersisted(jdbc: JdbcTemplate, start: Instant, end: Instant): Long {
        val expectedCount = ROWS.size.toLong()
        val verified = longArrayOf(0)
        for (size in ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES) {
            jdbc.query(
                ("select * from " + ChartWindowFeaturePolicy.tableName(size)
                        + " where window_end_time > ? and window_end_time <= ? and feature_version='chart-window-v1'"),
                RowCallbackHandler { rs: ResultSet ->
                    val key = Key(
                        size, rs.getLong("market_symbol_id"), rs.getString("interval_code"),
                        rs.getTimestamp("window_start_time").toInstant(), rs.getString("feature_version")
                    )
                    val expected = ROWS.remove(key)
                    Assertions.assertThat<ChartWindowFeatureRow?>(expected).`as`("Persisted feature %s", key)
                        .isNotNull()
                    Assertions.assertThat(rs.getString("exchange")).isEqualTo(expected!!.exchange)
                    Assertions.assertThat(rs.getString("market_type")).isEqualTo(expected.marketType)
                    Assertions.assertThat(rs.getString("symbol")).isEqualTo(expected.symbol)
                    Assertions.assertThat(rs.getInt("window_size")).isEqualTo(expected.windowSize)
                    Assertions.assertThat(rs.getTimestamp("window_end_time").toInstant())
                        .isEqualTo(expected.windowEndTime)
                    Assertions.assertThat(vector(rs.getString("embedding")))
                        .isEqualTo(vector(expected.embeddingLiteral!!))
                    Assertions.assertThat(rs.getDouble("price_change_pct")).isEqualTo(expected.priceChangePct)
                    Assertions.assertThat(rs.getDouble("volatility")).isEqualTo(expected.volatility)
                    Assertions.assertThat(rs.getDouble("volume_spike_ratio")).isEqualTo(expected.volumeSpikeRatio)
                    Assertions.assertThat(rs.getDouble("volume_trend_slope")).isEqualTo(expected.volumeTrendSlope)
                    Assertions.assertThat(rs.getBigDecimal("avg_quote_volume"))
                        .isEqualByComparingTo(expected.avgQuoteVolume)
                    Assertions.assertThat(rs.getBigDecimal("max_quote_volume"))
                        .isEqualByComparingTo(expected.maxQuoteVolume)
                    Assertions.assertThat(rs.getBigDecimal("total_quote_volume"))
                        .isEqualByComparingTo(expected.totalQuoteVolume)
                    verified[0]++
                }, Timestamp.from(start), Timestamp.from(end)
            )
        }
        Assertions.assertThat<Key?, ChartWindowFeatureRow?>(ROWS).`as`("Calculated features missing from DB").isEmpty()
        Assertions.assertThat(verified[0]).isEqualTo(expectedCount).isPositive()
        return verified[0]
    }

    private fun vector(text: String): FloatArray {
        val values: Array<String?> =
            text.substring(1, text.length - 1).split(",".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
        val result = FloatArray(values.size)
        for (i in values.indices) result[i] = values[i]!!.toFloat()
        return result
    }

    @kotlin.jvm.JvmRecord
    private data class Key(
        val size: Int,
        val symbolId: Long,
        val interval: String?,
        val start: Instant?,
        val version: String?
    )
}
