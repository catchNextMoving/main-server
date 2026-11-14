package wcwdfu.weasel.batch.binance.recovery

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class HistoricalMonthRecoveryRequestTest {
    @Test
    fun manualScopeOverridesHostScopeAndDoesNotRequireTargetMonthArgument() {
        val request = DailyMarketDataManualRequest.monthly(
            YearMonth.of(2023, 7), mutableListOf<String>("SPOT"), DailyMarketDataManualSymbolSelectionMode.ALL,
            mutableListOf<String>(), 1L, "admin@example.com", "repair", CLOCK.instant()
        )
        val resolved = HistoricalMonthRecoveryRequest.manual(
            request, MockEnvironment()
                .withProperty("market-types", "USD_M_FUTURES")
                .withProperty("symbols", "ETHUSDT")
                .withProperty("quote-assets", "BTC")
                .withProperty("max-symbols", "1")
                .withProperty("worker-count", "3"), CLOCK
        )

        Assertions.assertThat(resolved.targetMonth).isEqualTo(YearMonth.of(2023, 7))
        Assertions.assertThat<MarketType?>(resolved.marketTypes).containsExactly(MarketType.SPOT)
        Assertions.assertThat<String?>(resolved.symbols).isEmpty()
        Assertions.assertThat<String?>(resolved.quoteAssets).containsExactly("USDT")
        Assertions.assertThat(resolved.maxSymbols).isNull()
        Assertions.assertThat(resolved.symbolWorkerCount).isEqualTo(3)
    }

    @Test
    fun shouldUseSafeHistoricalRecoveryDefaults() {
        val request = HistoricalMonthRecoveryRequest.from(
            MockEnvironment().withProperty("target-month", "2023-07"),
            CLOCK
        )

        Assertions.assertThat(request.targetMonth).isEqualTo(YearMonth.parse("2023-07"))
        Assertions.assertThat<MarketType?>(request.marketTypes)
            .containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES)
        Assertions.assertThat<String?>(request.quoteAssets).containsExactly("USDT")
        Assertions.assertThat(request.sourceCheckWorkerCount).isEqualTo(16)
        Assertions.assertThat(request.symbolWorkerCount).isEqualTo(2)
    }

    @Test
    fun shouldRejectCurrentMonthBeforeMonthlyArchiveIsFinal() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            HistoricalMonthRecoveryRequest.from(
                MockEnvironment().withProperty("target-month", "2026-08"),
                CLOCK
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("target-month must be earlier than the current UTC month.")
    }

    companion object { private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC) }
}
