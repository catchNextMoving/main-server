package wcwdfu.weasel.batch.binance.infra.exchange

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus

class BinanceExchangeInfoClientTest {
    private val client = BinanceExchangeInfoClient(
        ObjectMapper(),
        Mockito.mock<BinanceRequestWeightLimiter>(BinanceRequestWeightLimiter::class.java)
    )

    @Test
    fun mapsObservedSpotAndUsdMFuturesStatuses() {
        Assertions.assertThat<MarketSymbolStatus?>(client.mapStatus("TRADING")).isEqualTo(MarketSymbolStatus.TRADING)
        Assertions.assertThat<MarketSymbolStatus?>(client.mapStatus("BREAK")).isEqualTo(MarketSymbolStatus.BREAK)
        Assertions.assertThat<MarketSymbolStatus?>(client.mapStatus("SETTLING")).isEqualTo(MarketSymbolStatus.HALT)
        Assertions.assertThat<MarketSymbolStatus?>(client.mapStatus("PENDING_TRADING"))
            .isEqualTo(MarketSymbolStatus.UNKNOWN)
        Assertions.assertThat<MarketSymbolStatus?>(client.mapStatus("CLOSE")).isEqualTo(MarketSymbolStatus.DELISTED)
    }
}
