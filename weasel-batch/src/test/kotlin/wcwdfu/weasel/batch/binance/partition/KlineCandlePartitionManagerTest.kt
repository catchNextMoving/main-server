package wcwdfu.weasel.batch.binance.partition

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.jdbc.core.JdbcTemplate
import java.time.YearMonth

class KlineCandlePartitionManagerTest {
    private val jdbcTemplate: JdbcTemplate? = Mockito.mock<JdbcTemplate>(JdbcTemplate::class.java)
    private val manager = KlineCandlePartitionManager(jdbcTemplate!!)

    @Test
    fun ensureMonthlyPartitionShouldUseKstPartitionBounds() {
        manager.ensureMonthlyPartition(YearMonth.of(2026, 5))

        val sqlCaptor = org.mockito.kotlin.argumentCaptor<String>()
        Mockito.verify<JdbcTemplate>(jdbcTemplate).execute(sqlCaptor.capture())

        Assertions.assertThat(sqlCaptor.lastValue)
            .contains("kline_candle_2026_05")
            .contains("from ('2026-05-01 00:00:00+09')")
            .contains("to ('2026-06-01 00:00:00+09')")
    }
}
