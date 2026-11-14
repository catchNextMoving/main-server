package wcwdfu.weasel.market.symbol

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant

class MarketSymbolObservationTest {
    @Test
    fun providerObservationTracksStateAndResetsMissingCount() {
        val symbol = symbol(MarketSymbolStatus.TRADING)
        val firstObservation = Instant.parse("2026-08-14T01:00:00Z")
        val secondObservation = Instant.parse("2026-08-15T01:00:00Z")

        symbol.observeProviderState(
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING,
            "TRADING",
            Instant.parse("2017-08-17T00:00:00Z"),
            null,
            firstObservation
        )
        symbol.recordMissingObservation(3, secondObservation)
        val changed = symbol.observeProviderState(
            "BTC",
            "USDT",
            MarketSymbolStatus.BREAK,
            "BREAK",
            Instant.parse("2017-08-17T00:00:00Z"),
            null,
            secondObservation
        )

        Assertions.assertThat(changed).isTrue()
        Assertions.assertThat<MarketSymbolStatus?>(symbol.status).isEqualTo(MarketSymbolStatus.BREAK)
        Assertions.assertThat(symbol.providerStatus).isEqualTo("BREAK")
        Assertions.assertThat(symbol.firstSeenAt).isEqualTo(firstObservation)
        Assertions.assertThat(symbol.lastSeenAt).isEqualTo(secondObservation)
        Assertions.assertThat(symbol.missingObservationCount).isZero()
    }

    @Test
    fun thirdMissingObservationOnDistinctUtcDateMarksSymbolDelisted() {
        val symbol = symbol(MarketSymbolStatus.TRADING)
        val observedAt = Instant.parse("2026-08-14T01:00:00Z")
        symbol.observeProviderState("BTC", "USDT", MarketSymbolStatus.TRADING, "TRADING", null, null, observedAt)

        Assertions.assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(1))).isFalse()
        Assertions.assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(2))).isFalse()
        Assertions.assertThat(symbol.missingObservationCount).isEqualTo(1)
        Assertions.assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(86400))).isFalse()
        Assertions.assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(172800))).isTrue()

        Assertions.assertThat<MarketSymbolStatus?>(symbol.status).isEqualTo(MarketSymbolStatus.DELISTED)
        Assertions.assertThat(symbol.providerStatus).isEqualTo("MISSING_FROM_EXCHANGE_INFO")
        Assertions.assertThat(symbol.providerDelistedAt).isEqualTo(observedAt.plusSeconds(172800))
        Assertions.assertThat(symbol.missingObservationCount).isEqualTo(3)
        Assertions.assertThat(symbol.lastMissingObservationDate).isEqualTo("2026-08-16")
    }

    @Test
    fun providerObservationResetsLastMissingObservationDate() {
        val symbol = symbol(MarketSymbolStatus.TRADING)
        val firstMissingAt = Instant.parse("2026-08-14T23:00:00Z")

        symbol.recordMissingObservation(3, firstMissingAt)
        symbol.observeProviderState(
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING,
            "TRADING",
            null,
            null,
            firstMissingAt.plusSeconds(3600)
        )

        Assertions.assertThat(symbol.missingObservationCount).isZero()
        Assertions.assertThat(symbol.lastMissingObservationDate).isNull()
    }

    private fun symbol(status: MarketSymbolStatus?): MarketSymbol {
        return MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            status!!
        )
    }
}
