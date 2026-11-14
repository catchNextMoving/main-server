package wcwdfu.weasel.batch.binance.daily.job

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.*

class ManualDailyBatchRequestFactoryTest {
    private val requestService: ManualBatchRequestService =
        Mockito.mock<ManualBatchRequestService>(ManualBatchRequestService::class.java)
    private val factory = ManualDailyBatchRequestFactory(
        requestService,
        MockEnvironment().withProperty("target-day", "2020-01-01")
            .withProperty("market-types", "USD_M_FUTURES").withProperty("symbols", "ETHUSDT"),
        CLOCK
    )

    @Test
    fun storedDailyScopeOverridesHostDefaults() {
        org.mockito.kotlin.whenever(requestService.require(1L)).thenReturn(
            DailyMarketDataManualRequest(
                LocalDate.parse("2026-08-13"),
                mutableListOf<String>("SPOT"),
                mutableListOf<String>("BTCUSDT"),
                mutableListOf<String>("1h"),
                mutableListOf<String>("USDT"),
                1L,
                "admin@example.com",
                null,
                CLOCK.instant()
            )
        )

        val request = factory.coordinatorRequest(1L).pipelineRequest!!.sourceCheckRequest

        Assertions.assertThat(request!!.targetDay).isEqualTo(LocalDate.parse("2026-08-13"))
        Assertions.assertThat<MarketType?>(request.marketTypes).containsExactly(MarketType.SPOT)
        Assertions.assertThat<String?>(request.symbols).containsExactly("BTCUSDT")
        Assertions.assertThat<String?>(request.intervals).containsExactly("1h")
    }

    @Test
    fun monthlyRequestCannotEnterDailyPipeline() {
        org.mockito.kotlin.whenever(requestService.require(2L)).thenReturn(
            DailyMarketDataManualRequest.monthly(
                YearMonth.of(2023, 7), mutableListOf<String>("SPOT"), DailyMarketDataManualSymbolSelectionMode.ALL,
                mutableListOf<String>(), 1L, "admin@example.com", null, CLOCK.instant()
            )
        )

        Assertions.assertThatThrownBy(ThrowingCallable { factory.coordinatorRequest(2L) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("Only DAILY requests can run the daily pipeline.")
    }

    companion object { private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-20T00:00:00Z"), ZoneOffset.UTC) }
}
