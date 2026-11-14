package wcwdfu.weasel.batch.binance.catalog.persistence

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.time.Clock
import java.util.*

class BinanceMarketSymbolResolverHistoricalTest {
    private val repository: MarketSymbolRepository =
        Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
    private val resolver = BinanceMarketSymbolResolver(repository, Clock.systemUTC())

    @Test
    fun shouldCreateHistoricalSymbolMetadataWithoutExchangeInfo() {
        org.mockito.kotlin.whenever(
            repository.findByExchangeAndMarketTypeAndSymbol(
                "BINANCE",
                "SPOT",
                "OLDUSDT"
            )
        )
            .thenReturn(Optional.empty<MarketSymbol>())
        org.mockito.kotlin.whenever(
            repository.saveAndFlush<MarketSymbol>(
                org.mockito.kotlin.any<MarketSymbol>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val result = resolver.findOrCreateHistorical(MarketType.SPOT, "oldusdt", "USDT")

        Assertions.assertThat(result.baseAsset).isEqualTo("OLD")
        Assertions.assertThat(result.quoteAsset).isEqualTo("USDT")
        Assertions.assertThat<MarketSymbolStatus?>(result.status).isEqualTo(MarketSymbolStatus.UNKNOWN)
    }

    @Test
    fun shouldPreserveExistingTradingStatusWhenFillingMissingMetadata() {
        val existing = MarketSymbol(
            Exchange.BINANCE,
            MarketType.USD_M_FUTURES,
            "BTCUSDT",
            null,
            null,
            MarketSymbolStatus.TRADING
        )
        org.mockito.kotlin.whenever(
            repository.findByExchangeAndMarketTypeAndSymbol(
                "BINANCE",
                "USD_M_FUTURES",
                "BTCUSDT"
            )
        )
            .thenReturn(Optional.of<MarketSymbol>(existing))
        org.mockito.kotlin.whenever(repository.saveAndFlush<MarketSymbol>(existing)).thenReturn(existing)

        resolver.findOrCreateHistorical(MarketType.USD_M_FUTURES, "BTCUSDT", "USDT")

        val captor = org.mockito.kotlin.argumentCaptor<MarketSymbol>()
        Mockito.verify<MarketSymbolRepository>(repository).saveAndFlush<MarketSymbol>(captor.capture())
        Assertions.assertThat<MarketSymbolStatus?>(captor.lastValue.status)
            .isEqualTo(MarketSymbolStatus.TRADING)
        Assertions.assertThat(captor.lastValue.quoteAsset).isEqualTo("USDT")
    }
}
