package wcwdfu.weasel.batch.binance.audit

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class HistoricalDayAuditRequestTest {
    @Test
    fun shouldUseBothMarketsAndUsdtByDefault() {
        val request = HistoricalDayAuditRequest.from(
            MockEnvironment().withProperty("target-day", "2023-08-15"),
            CLOCK
        )

        Assertions.assertThat(request.targetDay).isEqualTo(LocalDate.parse("2023-08-15"))
        Assertions.assertThat<MarketType?>(request.marketTypes)
            .containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES)
        Assertions.assertThat<String?>(request.quoteAssets).isEqualTo(mutableListOf<String>("USDT"))
        Assertions.assertThat(request.workerCount).isEqualTo(16)
    }

    @Test
    fun shouldRequireAnExplicitHistoricalDay() {
        Assertions.assertThatThrownBy(ThrowingCallable { HistoricalDayAuditRequest.from(MockEnvironment(), CLOCK) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("target-day is required for historical day audit.")
    }

    companion object { private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC) }
}
