package wcwdfu.weasel.batch.binance.daily.preparation

import java.util.Optional
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.batch.binance.infra.archive.BinanceKlineFileAvailability
import wcwdfu.weasel.market.collection.domain.*
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*

class DailyKlineSourceCheckWriterTest {
    @Test
    fun recordRaisesWarningWhenWarningAttemptStillHasMissingChecksum() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository? =
            Mockito.mock<DailyMarketDataSymbolRunRepository>(
                DailyMarketDataSymbolRunRepository::class.java
            )
        val writer = DailyKlineSourceCheckWriter(
            runRepository,
            fileRepository,
            symbolRunRepository!!
        )
        val run = DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            1,
            18,
            3,
            2
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val symbol = symbol()
        val symbolRun = DailyMarketDataSymbolRun(run, symbol, 2)
        val ready = file(symbolRun, 10L, "5m")
        val missingChecksum = file(symbolRun, 11L, "1h")
        org.mockito.kotlin.whenever(runRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<DailyMarketDataRun>(run))
        org.mockito.kotlin.whenever(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(java.util.List.of<DailyMarketDataExpectedFile>(ready, missingChecksum))

        val result = writer.record(
            1L,
            java.util.Map.of<Long, BinanceKlineFileAvailability>(
                10L, BinanceKlineFileAvailability(true, true),
                11L, BinanceKlineFileAvailability(true, false)
            ),
            java.util.Map.of<Long, String>(),
            Instant.parse("2026-08-14T11:00:00Z"),
            Duration.ofHours(1)
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(result.status)
            .isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY)
        Assertions.assertThat(result.readyFileCount).isEqualTo(1)
        Assertions.assertThat(result.missingFileCount).isEqualTo(1)
        Assertions.assertThat<String?>(result.missingFiles).containsExactly("SPOT:BTCUSDT:1h:MISSING_CHECKSUM")
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(ready.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.READY
        )
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(missingChecksum.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.MISSING_CHECKSUM
        )
        Assertions.assertThat<DailyMarketDataRunStatus?>(symbolRun.getStatus())
            .isEqualTo(DailyMarketDataRunStatus.SOURCE_NOT_READY)
        Assertions.assertThat(symbolRun.readyFileCount).isEqualTo(1)
        Assertions.assertThat(symbolRun.missingFileCount).isEqualTo(1)
    }

    @Test
    fun recordPersistsSuccessfulFilesAndDefersOnlyCheckErrorsWithoutConsumingMissingAttempt() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository? =
            Mockito.mock<DailyMarketDataSymbolRunRepository>(
                DailyMarketDataSymbolRunRepository::class.java
            )
        val writer = DailyKlineSourceCheckWriter(
            runRepository,
            fileRepository,
            symbolRunRepository!!
        )
        val run = DailyMarketDataRun(
            LocalDate.parse("2026-08-13"),
            "scope",
            6,
            12,
            3,
            2
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val symbolRun = DailyMarketDataSymbolRun(run, symbol(), 2)
        val ready = file(symbolRun, 10L, "5m")
        val checkError = file(symbolRun, 11L, "1h")
        org.mockito.kotlin.whenever(runRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<DailyMarketDataRun>(run))
        org.mockito.kotlin.whenever(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(java.util.List.of<DailyMarketDataExpectedFile>(ready, checkError))
        val checkedAt = Instant.parse("2026-08-14T11:00:00Z")

        val result = writer.record(
            1L,
            java.util.Map.of<Long, BinanceKlineFileAvailability>(10L, BinanceKlineFileAvailability(true, true)),
            java.util.Map.of<Long, String>(11L, "IllegalStateException: temporary network failure"),
            checkedAt,
            Duration.ofHours(1)
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(result.status)
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(result.sourceCheckAttemptCount).isZero()
        Assertions.assertThat(result.readyFileCount).isEqualTo(1)
        Assertions.assertThat(result.missingFileCount).isZero()
        Assertions.assertThat(result.checkErrorFileCount).isEqualTo(1)
        Assertions.assertThat<String?>(result.missingFiles).isEmpty()
        Assertions.assertThat<String?>(result.checkErrorFiles).containsExactly(
            "SPOT:BTCUSDT:1h:IllegalStateException: temporary network failure"
        )
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(ready.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.READY
        )
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(checkError.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.CHECK_ERROR
        )
        Assertions.assertThat(checkError.checkErrorMessage).isEqualTo(
            "IllegalStateException: temporary network failure"
        )
        Assertions.assertThat<DailyMarketDataRunStatus?>(symbolRun.getStatus())
            .isEqualTo(DailyMarketDataRunStatus.WAITING_SOURCE)
        Assertions.assertThat(symbolRun.sourceCheckAttemptCount).isZero()
        Assertions.assertThat(symbolRun.checkErrorFileCount).isEqualTo(1)

        val recovered = writer.record(
            1L,
            java.util.Map.of<Long, BinanceKlineFileAvailability>(11L, BinanceKlineFileAvailability(true, true)),
            java.util.Map.of<Long, String>(),
            checkedAt.plus(Duration.ofHours(1)),
            Duration.ofHours(1)
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(recovered.status).isEqualTo(DailyMarketDataRunStatus.READY)
        Assertions.assertThat(recovered.sourceCheckAttemptCount).isEqualTo(1)
        Assertions.assertThat(recovered.readyFileCount).isEqualTo(2)
        Assertions.assertThat(recovered.checkErrorFileCount).isZero()
        Assertions.assertThat<DailyMarketDataExpectedFileStatus?>(checkError.status).isEqualTo(
            DailyMarketDataExpectedFileStatus.READY
        )
        Assertions.assertThat(checkError.checkErrorMessage).isNull()
        Assertions.assertThat<DailyMarketDataRunStatus?>(symbolRun.getStatus())
            .isEqualTo(DailyMarketDataRunStatus.READY)
    }

    private fun symbol(): MarketSymbol {
        return MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
    }

    private fun file(symbolRun: DailyMarketDataSymbolRun, id: Long?, interval: String?): DailyMarketDataExpectedFile {
        val file = DailyMarketDataExpectedFile(
            symbolRun,
            interval,
            "https://data.binance.vision/BTCUSDT-" + interval + "-2026-08-13.zip"
        )
        ReflectionTestUtils.setField(file, "id", id)
        return file
    }
}
