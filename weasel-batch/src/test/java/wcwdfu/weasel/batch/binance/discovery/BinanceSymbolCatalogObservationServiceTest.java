package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.infra.BinanceExchangeInfoClient;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceSymbolCatalogObservationServiceTest {

    @Test
    void emptyExchangeInfoScopeShouldFailBeforePersistingAnEmptyObservation() {
        BinanceExchangeInfoClient client = mock(BinanceExchangeInfoClient.class);
        BinanceSymbolCatalogObservationService service = new BinanceSymbolCatalogObservationService(client);
        BinanceSymbolCatalogSyncRequest request = new BinanceSymbolCatalogSyncRequest(
            List.of(MarketType.SPOT),
            List.of("USDT"),
            3
        );
        when(client.listSymbols(MarketType.SPOT, List.of("USDT"))).thenReturn(List.of());

        assertThatThrownBy(() -> service.observe(request))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("returned no symbols");
    }
}
