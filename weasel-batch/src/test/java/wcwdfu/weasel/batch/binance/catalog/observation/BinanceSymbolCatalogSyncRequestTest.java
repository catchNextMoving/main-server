package wcwdfu.weasel.batch.binance.catalog.observation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceSymbolCatalogSyncRequestTest {

    @Test
    void fromUsesDailyAutomationDefaults() {
        BinanceSymbolCatalogSyncRequest request = BinanceSymbolCatalogSyncRequest.from(new MockEnvironment());

        assertThat(request.marketTypes()).containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES);
        assertThat(request.quoteAssets()).containsExactly("USDT");
        assertThat(request.missingObservationThreshold()).isEqualTo(3);
    }

    @Test
    void fromParsesExplicitScopeAndThreshold() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT")
            .withProperty("quote-assets", "usdt,usdc")
            .withProperty("missing-observation-threshold", "5");

        BinanceSymbolCatalogSyncRequest request = BinanceSymbolCatalogSyncRequest.from(environment);

        assertThat(request.marketTypes()).containsExactly(MarketType.SPOT);
        assertThat(request.quoteAssets()).isEqualTo(List.of("USDT", "USDC"));
        assertThat(request.missingObservationThreshold()).isEqualTo(5);
    }

    @Test
    void fromRejectsUnsupportedCoinMFutures() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "COIN_M_FUTURES");

        assertThatThrownBy(() -> BinanceSymbolCatalogSyncRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("COIN_M_FUTURES symbol catalog sync is not supported yet.");
    }
}
