package wcwdfu.weasel.batch.binance.catalog.observation

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.symbol.domain.MarketType

class BinanceSymbolCatalogSyncRequestTest {
    @Test
    fun fromUsesDailyAutomationDefaults() {
        val request = BinanceSymbolCatalogSyncRequest.from(MockEnvironment())

        Assertions.assertThat<MarketType?>(request.marketTypes)
            .containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES)
        Assertions.assertThat<String?>(request.quoteAssets).containsExactly("USDT")
        Assertions.assertThat(request.missingObservationThreshold).isEqualTo(3)
    }

    @Test
    fun fromParsesExplicitScopeAndThreshold() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("quote-assets", "usdt,usdc")
            .withProperty("missing-observation-threshold", "5")

        val request = BinanceSymbolCatalogSyncRequest.from(environment)

        Assertions.assertThat<MarketType?>(request.marketTypes).containsExactly(MarketType.SPOT)
        Assertions.assertThat<String?>(request.quoteAssets).isEqualTo(mutableListOf<String>("USDT", "USDC"))
        Assertions.assertThat(request.missingObservationThreshold).isEqualTo(5)
    }

    @Test
    fun fromRejectsUnsupportedCoinMFutures() {
        val environment = MockEnvironment()
            .withProperty("market-types", "COIN_M_FUTURES")

        Assertions.assertThatThrownBy(ThrowingCallable { BinanceSymbolCatalogSyncRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("COIN_M_FUTURES symbol catalog sync is not supported yet.")
    }
}
