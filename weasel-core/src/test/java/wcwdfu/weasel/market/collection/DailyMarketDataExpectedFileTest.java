package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyMarketDataExpectedFileTest {

    @Test
    void availabilityRequiresBothZipAndChecksum() {
        DailyMarketDataExpectedFile file = file();
        Instant checkedAt = Instant.parse("2026-08-14T11:00:00Z");

        file.recordAvailability(false, false, checkedAt);
        assertThat(file.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.MISSING_ZIP);

        file.recordAvailability(true, false, checkedAt);
        assertThat(file.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.MISSING_CHECKSUM);

        file.recordAvailability(true, true, checkedAt);
        assertThat(file.getStatus()).isEqualTo(DailyMarketDataExpectedFileStatus.READY);
    }

    private DailyMarketDataExpectedFile file() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            12,
            18,
            3,
            1
        );
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        DailyMarketDataSymbolRun symbolRun = new DailyMarketDataSymbolRun(run, symbol, 1);
        return new DailyMarketDataExpectedFile(
            symbolRun,
            "5m",
            "https://data.binance.vision/BTCUSDT-5m-2026-08-13.zip"
        );
    }
}
