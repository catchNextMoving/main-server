package wcwdfu.weasel.market.symbol;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class MarketSymbolObservationTest {

    @Test
    void providerObservationTracksStateAndResetsMissingCount() {
        MarketSymbol symbol = symbol(MarketSymbolStatus.TRADING);
        Instant firstObservation = Instant.parse("2026-08-14T01:00:00Z");
        Instant secondObservation = Instant.parse("2026-08-15T01:00:00Z");

        symbol.observeProviderState(
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING,
            "TRADING",
            Instant.parse("2017-08-17T00:00:00Z"),
            null,
            firstObservation
        );
        symbol.recordMissingObservation(3, secondObservation);
        boolean changed = symbol.observeProviderState(
            "BTC",
            "USDT",
            MarketSymbolStatus.BREAK,
            "BREAK",
            Instant.parse("2017-08-17T00:00:00Z"),
            null,
            secondObservation
        );

        assertThat(changed).isTrue();
        assertThat(symbol.getStatus()).isEqualTo(MarketSymbolStatus.BREAK);
        assertThat(symbol.getProviderStatus()).isEqualTo("BREAK");
        assertThat(symbol.getFirstSeenAt()).isEqualTo(firstObservation);
        assertThat(symbol.getLastSeenAt()).isEqualTo(secondObservation);
        assertThat(symbol.getMissingObservationCount()).isZero();
    }

    @Test
    void thirdMissingObservationOnDistinctUtcDateMarksSymbolDelisted() {
        MarketSymbol symbol = symbol(MarketSymbolStatus.TRADING);
        Instant observedAt = Instant.parse("2026-08-14T01:00:00Z");
        symbol.observeProviderState("BTC", "USDT", MarketSymbolStatus.TRADING, "TRADING", null, null, observedAt);

        assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(1))).isFalse();
        assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(2))).isFalse();
        assertThat(symbol.getMissingObservationCount()).isEqualTo(1);
        assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(86_400))).isFalse();
        assertThat(symbol.recordMissingObservation(3, observedAt.plusSeconds(172_800))).isTrue();

        assertThat(symbol.getStatus()).isEqualTo(MarketSymbolStatus.DELISTED);
        assertThat(symbol.getProviderStatus()).isEqualTo("MISSING_FROM_EXCHANGE_INFO");
        assertThat(symbol.getProviderDelistedAt()).isEqualTo(observedAt.plusSeconds(172_800));
        assertThat(symbol.getMissingObservationCount()).isEqualTo(3);
        assertThat(symbol.getLastMissingObservationDate()).isEqualTo("2026-08-16");
    }

    @Test
    void providerObservationResetsLastMissingObservationDate() {
        MarketSymbol symbol = symbol(MarketSymbolStatus.TRADING);
        Instant firstMissingAt = Instant.parse("2026-08-14T23:00:00Z");

        symbol.recordMissingObservation(3, firstMissingAt);
        symbol.observeProviderState(
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING,
            "TRADING",
            null,
            null,
            firstMissingAt.plusSeconds(3_600)
        );

        assertThat(symbol.getMissingObservationCount()).isZero();
        assertThat(symbol.getLastMissingObservationDate()).isNull();
    }

    private MarketSymbol symbol(MarketSymbolStatus status) {
        return new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            status
        );
    }
}
