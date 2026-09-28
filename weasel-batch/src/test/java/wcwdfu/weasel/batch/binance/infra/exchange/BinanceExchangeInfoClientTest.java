package wcwdfu.weasel.batch.binance.infra.exchange;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;

class BinanceExchangeInfoClientTest {

    private final BinanceExchangeInfoClient client = new BinanceExchangeInfoClient(new ObjectMapper(),
        org.mockito.Mockito.mock(wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter.class));

    @Test
    void mapsObservedSpotAndUsdMFuturesStatuses() {
        assertThat(client.mapStatus("TRADING")).isEqualTo(MarketSymbolStatus.TRADING);
        assertThat(client.mapStatus("BREAK")).isEqualTo(MarketSymbolStatus.BREAK);
        assertThat(client.mapStatus("SETTLING")).isEqualTo(MarketSymbolStatus.HALT);
        assertThat(client.mapStatus("PENDING_TRADING")).isEqualTo(MarketSymbolStatus.UNKNOWN);
        assertThat(client.mapStatus("CLOSE")).isEqualTo(MarketSymbolStatus.DELISTED);
    }
}
