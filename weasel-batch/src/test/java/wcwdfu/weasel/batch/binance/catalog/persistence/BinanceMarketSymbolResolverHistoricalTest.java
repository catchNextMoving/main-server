package wcwdfu.weasel.batch.binance.catalog.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

class BinanceMarketSymbolResolverHistoricalTest {

    private final MarketSymbolRepository repository = mock(MarketSymbolRepository.class);
    private final BinanceMarketSymbolResolver resolver = new BinanceMarketSymbolResolver(repository, Clock.systemUTC());

    @Test
    void shouldCreateHistoricalSymbolMetadataWithoutExchangeInfo() {
        when(repository.findByExchangeAndMarketTypeAndSymbol("BINANCE", "SPOT", "OLDUSDT"))
            .thenReturn(Optional.empty());
        when(repository.saveAndFlush(org.mockito.ArgumentMatchers.any(MarketSymbol.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        MarketSymbol result = resolver.findOrCreateHistorical(MarketType.SPOT, "oldusdt", "USDT");

        assertThat(result.getBaseAsset()).isEqualTo("OLD");
        assertThat(result.getQuoteAsset()).isEqualTo("USDT");
        assertThat(result.getStatus()).isEqualTo(MarketSymbolStatus.UNKNOWN);
    }

    @Test
    void shouldPreserveExistingTradingStatusWhenFillingMissingMetadata() {
        MarketSymbol existing = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.USD_M_FUTURES,
            "BTCUSDT",
            null,
            null,
            MarketSymbolStatus.TRADING
        );
        when(repository.findByExchangeAndMarketTypeAndSymbol("BINANCE", "USD_M_FUTURES", "BTCUSDT"))
            .thenReturn(Optional.of(existing));
        when(repository.saveAndFlush(existing)).thenReturn(existing);

        resolver.findOrCreateHistorical(MarketType.USD_M_FUTURES, "BTCUSDT", "USDT");

        ArgumentCaptor<MarketSymbol> captor = ArgumentCaptor.forClass(MarketSymbol.class);
        verify(repository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(MarketSymbolStatus.TRADING);
        assertThat(captor.getValue().getQuoteAsset()).isEqualTo("USDT");
    }
}
