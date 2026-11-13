package wcwdfu.weasel.batch.binance.importing.pending

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.*

class BinancePendingFileClaimServiceTest {
    private val dataFileRepository: MarketDataFileRepository? = Mockito.mock<MarketDataFileRepository>(
        MarketDataFileRepository::class.java
    )
    private val service = BinancePendingFileClaimService(
        dataFileRepository!!,
        Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
    )

    @Test
    fun claimShouldPassMonthRangeToRepository() {
        val request = BinancePendingIngestionRequest(
            100,
            10,
            java.util.List.of<MarketDataFileStatus>(MarketDataFileStatus.DISCOVERED),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("1h"),
            BinancePeriodFilter(
                MarketDataPeriodType.MONTHLY,
                YearMonth.of(2026, 5),
                YearMonth.of(2026, 5),
                null,
                null
            ),
            3,
            Duration.ofMinutes(60),
            Duration.ofMinutes(30)
        )

        service.claim(request, mutableListOf<String>("1h"), 10)

        Mockito.verify<MarketDataFileRepository>(dataFileRepository).claimQueueIds(
            org.mockito.kotlin.eq(mutableListOf<String>("DISCOVERED")),
            org.mockito.kotlin.eq(mutableListOf<String>("SPOT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(mutableListOf<String>("BTCUSDT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(mutableListOf<String>("USDT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(mutableListOf<String>("1h")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq("MONTHLY"),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(LocalDate.parse("2026-05-01")),
            org.mockito.kotlin.eq(LocalDate.parse("2026-06-01")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.any<Instant>(),
            org.mockito.kotlin.eq(3),
            org.mockito.kotlin.eq(10)
        )
    }

    @Test
    fun claimShouldPassDayRangeToRepository() {
        val request = BinancePendingIngestionRequest(
            100,
            10,
            java.util.List.of<MarketDataFileStatus>(MarketDataFileStatus.DISCOVERED),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("1h"),
            BinancePeriodFilter(
                MarketDataPeriodType.DAILY,
                null,
                null,
                LocalDate.parse("2026-05-17"),
                LocalDate.parse("2026-05-17")
            ),
            3,
            Duration.ofMinutes(60),
            Duration.ofMinutes(30)
        )

        service.claim(request, mutableListOf<String>("1h"), 10)

        Mockito.verify<MarketDataFileRepository>(dataFileRepository).claimQueueIds(
            org.mockito.kotlin.eq(mutableListOf<String>("DISCOVERED")),
            org.mockito.kotlin.eq(mutableListOf<String>("SPOT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(mutableListOf<String>("BTCUSDT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(mutableListOf<String>("USDT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(mutableListOf<String>("1h")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq("DAILY"),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.eq(LocalDate.parse("2026-05-17")),
            org.mockito.kotlin.eq(LocalDate.parse("2026-05-18")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.any<Instant>(),
            org.mockito.kotlin.eq(3),
            org.mockito.kotlin.eq(10)
        )
    }

    @Test
    fun expiredLeaseAtMaximumAttemptsShouldBecomeTerminalFailure() {
        val request = BinancePendingIngestionRequest(
            100,
            1,
            java.util.List.of<MarketDataFileStatus>(MarketDataFileStatus.DISCOVERED, MarketDataFileStatus.FAILED),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>(),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("1h"),
            BinancePeriodFilter(
                MarketDataPeriodType.DAILY,
                null,
                null,
                LocalDate.parse("2026-05-17"),
                LocalDate.parse("2026-05-17")
            ),
            3,
            Duration.ofMinutes(60),
            Duration.ofMinutes(30)
        )
        val dataFile = dataFile()
        val firstClaim = Instant.parse("2026-05-17T00:00:00Z")
        for (attempt in 0..2) {
            val claimedAt = firstClaim.plus(Duration.ofHours(attempt * 2L))
            dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)))
            if (attempt < 2) dataFile.markFailed("temporary error")
        }

        val shouldIngest = service.recoverOrClaim(
            dataFile,
            request,
            firstClaim.plus(Duration.ofHours(6))
        )

        Assertions.assertThat(shouldIngest).isFalse()
        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.FAILED)
        Assertions.assertThat(dataFile.leaseUntil).isNull()
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(3)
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
            LocalDate.parse("2026-05-17"),
            "https://data.binance.vision/BTCUSDT-1h-2026-05-17.zip"
        )
    }
}
