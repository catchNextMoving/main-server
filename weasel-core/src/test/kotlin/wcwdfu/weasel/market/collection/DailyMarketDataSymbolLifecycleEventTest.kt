package wcwdfu.weasel.market.collection

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant
import java.time.LocalDate

class DailyMarketDataSymbolLifecycleEventTest {
    private val run = DailyMarketDataRun(
        LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
    )
    private val symbol = MarketSymbol(
        Exchange.BINANCE,
        MarketType.SPOT,
        "BTCUSDT",
        "BTC",
        "USDT",
        MarketSymbolStatus.TRADING
    )
    private val occurredAt: Instant? = Instant.parse("2026-08-17T00:30:00Z")

    @Test
    fun newEventRejectsUnsupportedReasonCode() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            DailyMarketDataSymbolLifecycleEvent(
                DailyMarketDataSymbolLifecycleEventType.NEW,
                run,
                symbol,
                occurredAt!!,
                DailyMarketDataSymbolLifecycleReasonCode.PROVIDER_STATUS_DELISTED
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun unsupportedCompletedEventRequiresReasonCode() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            DailyMarketDataSymbolLifecycleEvent(
                DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED,
                run,
                symbol,
                occurredAt!!,
                null
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
    }
}
