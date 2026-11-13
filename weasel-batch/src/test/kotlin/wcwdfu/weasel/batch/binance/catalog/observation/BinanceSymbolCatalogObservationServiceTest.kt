package wcwdfu.weasel.batch.binance.catalog.observation

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.batch.binance.infra.exchange.BinanceExchangeInfoClient
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BinanceSymbolCatalogObservationServiceTest {
    @Test
    fun emptyExchangeInfoScopeShouldFailBeforePersistingAnEmptyObservation() {
        val client: BinanceExchangeInfoClient =
            Mockito.mock<BinanceExchangeInfoClient>(BinanceExchangeInfoClient::class.java)
        val service = BinanceSymbolCatalogObservationService(
            client,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        )
        val request = BinanceSymbolCatalogSyncRequest(
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("USDT"),
            3
        )
        org.mockito.kotlin.whenever(
            client.listSymbols(
                MarketType.SPOT,
                mutableListOf<String>("USDT")
            )
        ).thenReturn(mutableListOf<BinanceSymbolInfo>())

        Assertions.assertThatThrownBy(ThrowingCallable { service.observe(request) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("returned no symbols")
    }
}
