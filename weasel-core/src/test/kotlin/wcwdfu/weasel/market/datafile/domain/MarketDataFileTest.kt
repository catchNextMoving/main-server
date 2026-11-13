package wcwdfu.weasel.market.datafile.domain

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class MarketDataFileTest {
    @Test
    fun claimShouldStartLeaseAndIncrementAttemptCount() {
        val dataFile = dataFile()
        val claimedAt = Instant.parse("2026-08-14T00:00:00Z")

        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)))

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTING)
        Assertions.assertThat(dataFile.claimedAt).isEqualTo(claimedAt)
        Assertions.assertThat(dataFile.leaseUntil).isEqualTo(claimedAt.plus(Duration.ofHours(1)))
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(1)
    }

    @Test
    fun failedAttemptShouldReleaseLeaseAndKeepRetrySchedule() {
        val dataFile = dataFile()
        val claimedAt = Instant.parse("2026-08-14T00:00:00Z")
        val nextAttemptAt = claimedAt.plus(Duration.ofMinutes(90))
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)))

        dataFile.markFailed("temporary error", nextAttemptAt)

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.FAILED)
        Assertions.assertThat(dataFile.leaseUntil).isNull()
        Assertions.assertThat(dataFile.nextAttemptAt).isEqualTo(nextAttemptAt)
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(1)
    }

    @Test
    fun successfulRetryShouldClearLeaseAndRetrySchedule() {
        val dataFile = dataFile()
        val firstClaim = Instant.parse("2026-08-14T00:00:00Z")
        dataFile.markClaimed(firstClaim, firstClaim.plus(Duration.ofHours(1)))
        dataFile.markFailed("temporary error", firstClaim.plus(Duration.ofHours(2)))
        val secondClaim = firstClaim.plus(Duration.ofHours(2))
        dataFile.markClaimed(secondClaim, secondClaim.plus(Duration.ofHours(1)))

        dataFile.markImported(10, 10)

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTED)
        Assertions.assertThat(dataFile.leaseUntil).isNull()
        Assertions.assertThat(dataFile.nextAttemptAt).isNull()
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(2)
    }

    @Test
    fun successfulImportShouldRetainDeduplicationWarning() {
        val dataFile = dataFile()

        dataFile.markImported(2, 1, 1, "Collapsed 1 exact duplicate Binance kline row.")

        Assertions.assertThat(dataFile.rowCount).isEqualTo(2)
        Assertions.assertThat(dataFile.importedRowCount).isEqualTo(1)
        Assertions.assertThat(dataFile.deduplicatedRowCount).isEqualTo(1)
        Assertions.assertThat(dataFile.ingestionWarningMessage).contains("exact duplicate")
    }

    @Test
    fun successfulImportShouldAllowSourceGapWarningWithoutDeduplication() {
        val dataFile = dataFile()

        dataFile.markImported(10, 10, 0, "Accepted 1 Binance source gap containing 2 missing intervals.")

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTED)
        Assertions.assertThat(dataFile.deduplicatedRowCount).isZero()
        Assertions.assertThat(dataFile.ingestionWarningMessage).contains("source gap")
    }

    private fun dataFile(): MarketDataFile {
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
        return MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "1h",
            MarketDataPeriodType.DAILY,
            LocalDate.parse("2026-08-13"),
            "https://data.binance.vision/BTCUSDT-1h-2026-08-13.zip"
        )
    }
}
