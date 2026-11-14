package wcwdfu.weasel.market.api

import wcwdfu.weasel.market.api.response.MarketCatalogAssetClassResponse
import wcwdfu.weasel.market.api.response.MarketCatalogExchangeResponse
import wcwdfu.weasel.market.api.response.MarketCatalogInstrumentTypeResponse
import wcwdfu.weasel.market.api.response.MarketCatalogResponse
import wcwdfu.weasel.market.api.response.MarketListingResponse

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import wcwdfu.weasel.market.api.response.*
import wcwdfu.weasel.market.service.MarketDataQueryService

@Tag("medium")
class MarketControllerCatalogContractTest {
    private val queryService: MarketDataQueryService =
        Mockito.mock<MarketDataQueryService>(MarketDataQueryService::class.java)
    private val mockMvc = MockMvcBuilders.standaloneSetup(MarketController(queryService)).build()

    @Test
    @kotlin.Throws(Exception::class)
    fun catalogShouldPreserveExistingFieldsAndExposeDefaultAndStatus() {
        org.mockito.kotlin.whenever(queryService.catalog()).thenReturn(catalog("binance-perp-btcusdt"))

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/market/catalog"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.defaultListingId").value("binance-perp-btcusdt"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.assetClasses[0].id").value("crypto"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.exchanges[0].id").value("BINANCE"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.instrumentTypes[0].id").value("perpetual_future"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.symbols[0].id").value("binance-perp-btcusdt"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.symbols[0].status").value("TRADING"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.symbols[0].tradingSupported").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.symbols[0].supportedTimeframes[0]").value("5m"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun catalogShouldSerializeMissingDefaultAsNull() {
        org.mockito.kotlin.whenever(queryService.catalog()).thenReturn(catalog(null))

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/market/catalog"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.defaultListingId").isEmpty())
    }

    private fun catalog(defaultListingId: String?): MarketCatalogResponse {
        return MarketCatalogResponse(
            defaultListingId,
            java.util.List.of<MarketCatalogAssetClassResponse>(MarketCatalogAssetClassResponse("crypto", "Crypto")),
            java.util.List.of<MarketCatalogExchangeResponse>(
                MarketCatalogExchangeResponse(
                    "BINANCE",
                    "Binance",
                    mutableListOf<String>("crypto")
                )
            ),
            java.util.List.of<MarketCatalogInstrumentTypeResponse>(
                MarketCatalogInstrumentTypeResponse(
                    "perpetual_future",
                    "perpetual_future",
                    "crypto",
                    "BINANCE",
                    "derivative",
                    "futures"
                )
            ),
            java.util.List.of<MarketListingResponse>(
                MarketListingResponse(
                    "binance-perp-btcusdt",
                    "crypto",
                    "BINANCE",
                    "perpetual_future",
                    "derivative",
                    "USD_M_FUTURES",
                    "futures",
                    "BTCUSDT",
                    "TRADING",
                    true,
                    "BTC/USDT Perp",
                    "BTC",
                    "USDT",
                    "binance",
                    "USDT",
                    mutableListOf<String>("5m")
                )
            )
        )
    }
}
