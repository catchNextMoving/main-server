package wcwdfu.weasel.market.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.market.api.response.MarketCatalogAssetClassResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogExchangeResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogInstrumentTypeResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogResponse;
import wcwdfu.weasel.market.api.response.MarketListingResponse;
import wcwdfu.weasel.market.service.MarketDataQueryService;

@Tag("medium")
class MarketControllerCatalogContractTest {

    private final MarketDataQueryService queryService = mock(MarketDataQueryService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new MarketController(queryService)).build();

    @Test
    void catalogShouldPreserveExistingFieldsAndExposeDefaultAndStatus() throws Exception {
        when(queryService.catalog()).thenReturn(catalog("binance-perp-btcusdt"));

        mockMvc.perform(get("/api/v1/market/catalog"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.defaultListingId").value("binance-perp-btcusdt"))
            .andExpect(jsonPath("$.assetClasses[0].id").value("crypto"))
            .andExpect(jsonPath("$.exchanges[0].id").value("BINANCE"))
            .andExpect(jsonPath("$.instrumentTypes[0].id").value("perpetual_future"))
            .andExpect(jsonPath("$.symbols[0].id").value("binance-perp-btcusdt"))
            .andExpect(jsonPath("$.symbols[0].status").value("TRADING"))
            .andExpect(jsonPath("$.symbols[0].tradingSupported").value(true))
            .andExpect(jsonPath("$.symbols[0].supportedTimeframes[0]").value("5m"));
    }

    @Test
    void catalogShouldSerializeMissingDefaultAsNull() throws Exception {
        when(queryService.catalog()).thenReturn(catalog(null));

        mockMvc.perform(get("/api/v1/market/catalog"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.defaultListingId").isEmpty());
    }

    private MarketCatalogResponse catalog(String defaultListingId) {
        return new MarketCatalogResponse(
            defaultListingId,
            List.of(new MarketCatalogAssetClassResponse("crypto", "Crypto")),
            List.of(new MarketCatalogExchangeResponse("BINANCE", "Binance", List.of("crypto"))),
            List.of(new MarketCatalogInstrumentTypeResponse(
                "perpetual_future",
                "perpetual_future",
                "crypto",
                "BINANCE",
                "derivative",
                "futures"
            )),
            List.of(new MarketListingResponse(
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
                List.of("5m")
            ))
        );
    }
}
