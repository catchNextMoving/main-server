package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.infra.BinanceExchangeInfoClient;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceSymbolCatalogSyncServiceTest {

    @Test
    void emptyExchangeInfoScopeShouldFailBeforeMarkingEveryExistingSymbolMissing() {
        BinanceExchangeInfoClient client = mock(BinanceExchangeInfoClient.class);
        BinanceSymbolCatalogWriter writer = mock(BinanceSymbolCatalogWriter.class);
        BinanceSymbolCatalogSyncService service = new BinanceSymbolCatalogSyncService(client, writer);
        BinanceSymbolCatalogSyncRequest request = new BinanceSymbolCatalogSyncRequest(
            List.of(MarketType.SPOT),
            List.of("USDT"),
            3
        );
        when(client.listSymbols(MarketType.SPOT, List.of("USDT"))).thenReturn(List.of());

        assertThatThrownBy(() -> service.synchronize(request))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("returned no symbols");

        verify(writer, never()).synchronize(
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.anyInt()
        );
    }
}
