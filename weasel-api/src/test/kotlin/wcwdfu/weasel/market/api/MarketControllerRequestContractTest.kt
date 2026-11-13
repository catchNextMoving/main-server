package wcwdfu.weasel.market.api

import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.service.MarketCatalogDefaultPolicy
import wcwdfu.weasel.market.service.MarketDataQueryService
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository

@Tag("medium")
class MarketControllerRequestContractTest {
    private val symbols = mock<MarketSymbolRepository>()
    private val intervals = mock<KlineIntervalRepository>()
    private val candles = mock<KlineCandleRepository>()
    private val service = MarketDataQueryService(symbols, intervals, candles, MarketCatalogDefaultPolicy())
    private val mockMvc = MockMvcBuilders.standaloneSetup(MarketController(service))
        .setControllerAdvice(MarketApiExceptionHandler())
        .build()

    @ParameterizedTest
    @CsvSource(
        "/api/v1/market/candles,listingId,timeframe,5m",
        "/api/v1/market/candles,timeframe,listingId,binance-perp-btcusdt",
        "/api/v1/market/candles/latest,listingId,timeframe,5m",
        "/api/v1/market/candles/latest,timeframe,listingId,binance-perp-btcusdt"
    )
    fun missingRequiredTextReturnsStructuredBadRequest(path: String, missing: String, present: String, value: String) {
        mockMvc.perform(get(path).param(present, value))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("MARKET_INVALID_REQUEST"))
            .andExpect(jsonPath("$.details.parameter").value(missing))
        verifyNoInteractions(symbols, intervals, candles)
    }
}
