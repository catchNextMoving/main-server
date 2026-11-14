package wcwdfu.weasel.batch.search.feature.generation

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatcher
import org.mockito.Mockito
import org.springframework.jdbc.core.BatchPreparedStatementSetter
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Instant

class ChartWindowFeatureV2ScopeTest {
    @Test
    fun extendedV1WindowsDoNotRequireUnsupportedV2Tables() {
        val jdbc: JdbcTemplate = Mockito.mock<JdbcTemplate>(JdbcTemplate::class.java)
        val writer = ChartWindowFeatureWriter(jdbc)
        val start = Instant.parse("2024-01-01T00:00:00Z")
        val end = start.plusSeconds(86400L * 168)
        val row = ChartWindowFeatureRow(
            1, "BINANCE", "SPOT", "BTCUSDT", "1d", 168,
            start, end, "chart-window-v1", "[1,2,3]", 1.0, 1.0,
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 1.0, 1.0
        )
        org.mockito.kotlin.whenever(
            jdbc.batchUpdate(
                org.mockito.kotlin.any<String>(),
                org.mockito.kotlin.any<BatchPreparedStatementSetter>()
            )
        ).thenReturn(intArrayOf(1))

        Assertions.assertThat(writer.writeAll(168, java.util.List.of<ChartWindowFeatureRow>(row))).isEqualTo(1)
        writer.deleteRange(168, 1, "1d", "chart-window-v1", ChartWindowFeatureTargetRange(start, end, end, true))

        Mockito.verify<JdbcTemplate>(jdbc).batchUpdate(
            org.mockito.kotlin.argThat<String>(ArgumentMatcher { statement: String -> statement.contains("chart_window_feature_fixed_168") }),
            org.mockito.kotlin.any<BatchPreparedStatementSetter>()
        )
        Mockito.verify<JdbcTemplate>(jdbc, Mockito.never()).batchUpdate(
            org.mockito.kotlin.argThat<String>(ArgumentMatcher { statement: String -> statement.contains("chart_window_price_feature") }),
            org.mockito.kotlin.any<BatchPreparedStatementSetter>()
        )
        Mockito.verify<JdbcTemplate>(jdbc, Mockito.never()).update(
            org.mockito.kotlin.argThat<String>(ArgumentMatcher { statement: String -> statement.contains("chart_window_price_feature") }),
            org.mockito.kotlin.anyVararg<Any>()
        )
    }
}
