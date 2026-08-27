package wcwdfu.weasel.market.datafile.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class MarketDataFileTest {

    @Test
    void claimShouldStartLeaseAndIncrementAttemptCount() {
        MarketDataFile dataFile = dataFile();
        Instant claimedAt = Instant.parse("2026-08-14T00:00:00Z");

        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)));

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTING);
        assertThat(dataFile.getClaimedAt()).isEqualTo(claimedAt);
        assertThat(dataFile.getLeaseUntil()).isEqualTo(claimedAt.plus(Duration.ofHours(1)));
        assertThat(dataFile.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void failedAttemptShouldReleaseLeaseAndKeepRetrySchedule() {
        MarketDataFile dataFile = dataFile();
        Instant claimedAt = Instant.parse("2026-08-14T00:00:00Z");
        Instant nextAttemptAt = claimedAt.plus(Duration.ofMinutes(90));
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)));

        dataFile.markFailed("temporary error", nextAttemptAt);

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.FAILED);
        assertThat(dataFile.getLeaseUntil()).isNull();
        assertThat(dataFile.getNextAttemptAt()).isEqualTo(nextAttemptAt);
        assertThat(dataFile.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void successfulRetryShouldClearLeaseAndRetrySchedule() {
        MarketDataFile dataFile = dataFile();
        Instant firstClaim = Instant.parse("2026-08-14T00:00:00Z");
        dataFile.markClaimed(firstClaim, firstClaim.plus(Duration.ofHours(1)));
        dataFile.markFailed("temporary error", firstClaim.plus(Duration.ofHours(2)));
        Instant secondClaim = firstClaim.plus(Duration.ofHours(2));
        dataFile.markClaimed(secondClaim, secondClaim.plus(Duration.ofHours(1)));

        dataFile.markImported(10, 10);

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTED);
        assertThat(dataFile.getLeaseUntil()).isNull();
        assertThat(dataFile.getNextAttemptAt()).isNull();
        assertThat(dataFile.getAttemptCount()).isEqualTo(2);
    }

    @Test
    void successfulImportShouldRetainDeduplicationWarning() {
        MarketDataFile dataFile = dataFile();

        dataFile.markImported(2, 1, 1, "Collapsed 1 exact duplicate Binance kline row.");

        assertThat(dataFile.getRowCount()).isEqualTo(2);
        assertThat(dataFile.getImportedRowCount()).isEqualTo(1);
        assertThat(dataFile.getDeduplicatedRowCount()).isEqualTo(1);
        assertThat(dataFile.getIngestionWarningMessage()).contains("exact duplicate");
    }

    @Test
    void successfulImportShouldAllowSourceGapWarningWithoutDeduplication() {
        MarketDataFile dataFile = dataFile();

        dataFile.markImported(10, 10, 0, "Accepted 1 Binance source gap containing 2 missing intervals.");

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTED);
        assertThat(dataFile.getDeduplicatedRowCount()).isZero();
        assertThat(dataFile.getIngestionWarningMessage()).contains("source gap");
    }

    private MarketDataFile dataFile() {
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        return new MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "1h",
            MarketDataPeriodType.DAILY,
            LocalDate.parse("2026-08-13"),
            "https://data.binance.vision/BTCUSDT-1h-2026-08-13.zip"
        );
    }
}
