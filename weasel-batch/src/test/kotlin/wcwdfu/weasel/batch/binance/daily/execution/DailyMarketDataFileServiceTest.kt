package wcwdfu.weasel.batch.binance.daily.execution

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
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
import java.util.*

class DailyMarketDataFileServiceTest {
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository? =
        Mockito.mock<DailyMarketDataExpectedFileRepository>(
            DailyMarketDataExpectedFileRepository::class.java
        )
    private val dataFileRepository: MarketDataFileRepository = Mockito.mock<MarketDataFileRepository>(
        MarketDataFileRepository::class.java
    )
    private val service = DailyMarketDataFileService(
        expectedFileRepository!!,
        dataFileRepository,
        Clock.fixed(NOW, ZoneOffset.UTC)
    )

    @Test
    fun claimShouldStartAFileLeaseAndIncrementAttempt() {
        val dataFile = dataFile()
        org.mockito.kotlin.whenever(dataFileRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<MarketDataFile>(dataFile))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val claimed = service.claimForIngestion(1L, request())

        Assertions.assertThat<MarketDataFile?>(claimed).isSameAs(dataFile)
        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTING)
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(1)
        Assertions.assertThat(dataFile.leaseUntil).isEqualTo(NOW.plus(Duration.ofHours(1)))
    }

    @Test
    fun claimShouldNotStealAnActiveFileLease() {
        val dataFile = dataFile()
        val now: Instant = NOW
        dataFile.markClaimed(now, now.plus(Duration.ofHours(1)))
        org.mockito.kotlin.whenever(dataFileRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<MarketDataFile>(dataFile))

        val claimed = service.claimForIngestion(1L, request())

        Assertions.assertThat<MarketDataFile?>(claimed).isNull()
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(1)
    }

    @Test
    fun cumulativeAttemptCountShouldNotBlockANewDailyPipelinePass() {
        val dataFile = dataFile()
        val previousAttempt: Instant = NOW.minus(Duration.ofHours(2))
        for (attempt in 0..2) {
            dataFile.markClaimed(previousAttempt, previousAttempt.plus(Duration.ofMinutes(30)))
            dataFile.markFailed("previous failure")
        }
        org.mockito.kotlin.whenever(dataFileRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<MarketDataFile>(dataFile))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val claimed = service.claimForIngestion(1L, request())

        Assertions.assertThat<MarketDataFile?>(claimed).isSameAs(dataFile)
        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTING)
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(4)
    }

    @Test
    fun summarizeAddsImportedSourceCandleRowsAcrossFiles() {
        val fiveMinuteFile = dataFile()
        val hourlyFile = dataFile()
        val now = Instant.parse("2026-08-17T00:00:00Z")
        fiveMinuteFile.markClaimed(now, now.plus(Duration.ofMinutes(10)))
        fiveMinuteFile.markImported(288, 288)
        hourlyFile.markClaimed(now, now.plus(Duration.ofMinutes(10)))
        hourlyFile.markImported(24, 24)
        org.mockito.kotlin.whenever(dataFileRepository.findAllById(mutableListOf<Long>(1L, 2L)))
            .thenReturn(java.util.List.of<MarketDataFile>(fiveMinuteFile, hourlyFile))

        val summary = service.summarize(mutableListOf<Long>(1L, 2L))

        Assertions.assertThat(summary.importedFileCount).isEqualTo(2)
        Assertions.assertThat(summary.sourceCandleRowCount).isEqualTo(312)
    }

    private fun request(): DailyMarketDataPipelineRequest {
        return DailyMarketDataPipelineRequest(
            DailyKlineSourceCheckRequest(
                LocalDate.parse("2026-08-13"),
                java.util.List.of<MarketType>(MarketType.SPOT),
                mutableListOf<String>(),
                mutableListOf<String>("USDT"),
                mutableListOf<String>("5m", "1h", "1d"),
                12,
                18,
                3,
                Duration.ofHours(1),
                4
            ),
            2,
            Duration.ofHours(1),
            Duration.ofHours(6),
            mutableListOf<String>("1h"),
            mutableListOf<Int>(24),
            "chart-window-v1"
        )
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

    companion object { private val NOW: Instant = Instant.parse("2026-08-17T00:00:00Z") }
}
