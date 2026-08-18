package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataSymbolLifecycleEventTest {

    private final DailyMarketDataRun run = new DailyMarketDataRun(
        LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
    );
    private final MarketSymbol symbol = new MarketSymbol(
        Exchange.BINANCE,
        MarketType.SPOT,
        "BTCUSDT",
        "BTC",
        "USDT",
        MarketSymbolStatus.TRADING
    );
    private final Instant occurredAt = Instant.parse("2026-08-17T00:30:00Z");

    @Test
    void newEventRejectsUnsupportedReasonCode() {
        assertThatThrownBy(() -> new DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            occurredAt,
            DailyMarketDataSymbolLifecycleReasonCode.PROVIDER_STATUS_DELISTED
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unsupportedCompletedEventRequiresReasonCode() {
        assertThatThrownBy(() -> new DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED,
            run,
            symbol,
            occurredAt,
            null
        )).isInstanceOf(IllegalArgumentException.class);
    }
}
