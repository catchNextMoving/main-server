package wcwdfu.weasel.batch.binance.daily.preparation

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.batch.binance.infra.archive.BinanceKlineFileAvailability
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataClient
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.*

class DailyKlineSourceReadinessServiceTest {
    @Test
    fun checkRecordsAvailabilityReturnedByBoundedWorkers() {
        val fixture = fixture()
        org.mockito.kotlin.whenever(
            fixture.publicDataClient!!.checkDailyKlineFile(
                MarketType.SPOT,
                "BTCUSDT",
                "5m",
                LocalDate.parse("2026-08-13")
            )
        ).thenReturn(BinanceKlineFileAvailability(true, true))
        org.mockito.kotlin.whenever(
            fixture.publicDataClient.checkDailyKlineFile(
                MarketType.SPOT,
                "BTCUSDT",
                "1h",
                LocalDate.parse("2026-08-13")
            )
        ).thenReturn(BinanceKlineFileAvailability(false, false))
        val expected = DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.READY,
            1,
            6,
            18,
            1,
            1,
            0,
            0,
            mutableListOf<String>(),
            mutableListOf<String>()
        )
        org.mockito.kotlin.whenever(
            fixture.checkWriter!!.record(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<MutableMap<Long, BinanceKlineFileAvailability>>(),
                org.mockito.kotlin.anyOrNull<MutableMap<Long, String>>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(expected)

        val result = fixture.service!!.check(fixture.request!!)

        Assertions.assertThat<DailyKlineSourceCheckResult?>(result).isEqualTo(expected)
        val availabilityCaptor =
            org.mockito.kotlin.argumentCaptor<MutableMap<Long, BinanceKlineFileAvailability>>()
        val errorCaptor =
            org.mockito.kotlin.argumentCaptor<MutableMap<Long, String>>()
        Mockito.verify<DailyKlineSourceCheckWriter>(fixture.checkWriter).record(
            org.mockito.kotlin.eq(1L),
            availabilityCaptor.capture(),
            errorCaptor.capture(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.eq(Duration.ofHours(1))
        )
        Assertions.assertThat(availabilityCaptor.lastValue.get(10L)!!.ready()).isTrue()
        Assertions.assertThat<Long?, String?>(errorCaptor.lastValue).isEmpty()
    }

    @Test
    fun networkFailureIsRecordedSeparatelyWithoutDiscardingSuccessfulChecks() {
        val fixture = fixture()
        org.mockito.kotlin.whenever(
            fixture.publicDataClient!!.checkDailyKlineFile(
                MarketType.SPOT,
                "BTCUSDT",
                "5m",
                LocalDate.parse("2026-08-13")
            )
        ).thenReturn(BinanceKlineFileAvailability(true, true))
        org.mockito.kotlin.whenever(
            fixture.publicDataClient.checkDailyKlineFile(
                MarketType.SPOT,
                "BTCUSDT",
                "1h",
                LocalDate.parse("2026-08-13")
            )
        ).thenThrow(IllegalStateException("temporary network failure"))
        val expected = DailyKlineSourceCheckResult(
            1L,
            DailyMarketDataRunStatus.WAITING_SOURCE,
            0,
            6,
            18,
            2,
            1,
            0,
            1,
            mutableListOf<String>(),
            mutableListOf<String>("SPOT:BTCUSDT:1h:IllegalStateException: temporary network failure")
        )
        org.mockito.kotlin.whenever(
            fixture.checkWriter!!.record(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<MutableMap<Long, BinanceKlineFileAvailability>>(),
                org.mockito.kotlin.anyOrNull<MutableMap<Long, String>>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(expected)

        val result = fixture.service!!.check(fixture.request!!)

        Assertions.assertThat<DailyKlineSourceCheckResult?>(result).isEqualTo(expected)
        val availabilityCaptor =
            org.mockito.kotlin.argumentCaptor<MutableMap<Long, BinanceKlineFileAvailability>>()
        val errorCaptor =
            org.mockito.kotlin.argumentCaptor<MutableMap<Long, String>>()
        Mockito.verify<DailyKlineSourceCheckWriter>(fixture.checkWriter).record(
            org.mockito.kotlin.eq(1L),
            availabilityCaptor.capture(),
            errorCaptor.capture(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.eq(Duration.ofHours(1))
        )
        Assertions.assertThat<Long?, BinanceKlineFileAvailability?>(availabilityCaptor.lastValue).containsOnlyKeys(10L)
        Assertions.assertThat<Long?, String?>(errorCaptor.lastValue)
            .containsEntry(11L, "IllegalStateException: temporary network failure")
    }

    private fun fixture(): Fixture {
        val manifestService: DailyKlineSourceManifestService =
            Mockito.mock<DailyKlineSourceManifestService>(DailyKlineSourceManifestService::class.java)
        val fileRepository: DailyMarketDataExpectedFileRepository =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val publicDataClient: BinancePublicDataClient? =
            Mockito.mock<BinancePublicDataClient>(BinancePublicDataClient::class.java)
        val checkWriter: DailyKlineSourceCheckWriter? =
            Mockito.mock<DailyKlineSourceCheckWriter>(DailyKlineSourceCheckWriter::class.java)
        val service = DailyKlineSourceReadinessService(
            manifestService,
            fileRepository,
            publicDataClient!!,
            checkWriter!!,
            Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
        )
        val request = DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>(),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("5m", "1h"),
            6,
            18,
            3,
            Duration.ofHours(1),
            2
        )
        val run = DailyMarketDataRun(
            request.targetDay,
            request.scopeKey(),
            12,
            18,
            3,
            2
        )
        ReflectionTestUtils.setField(run, "id", 1L)
        val symbolRun = symbolRun(run)
        val fiveMinuteFile = file(symbolRun, 10L, "5m")
        val hourlyFile = file(symbolRun, 11L, "1h")
        org.mockito.kotlin.whenever(manifestService.getOrCreate(request)).thenReturn(run)
        org.mockito.kotlin.whenever(fileRepository.findAllByDailyRunIdOrderByIdAsc(1L))
            .thenReturn(java.util.List.of<DailyMarketDataExpectedFile>(fiveMinuteFile, hourlyFile))
        return Fixture(service, request, publicDataClient, checkWriter)
    }

    private fun symbolRun(run: DailyMarketDataRun?): DailyMarketDataSymbolRun {
        val symbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        )
        return DailyMarketDataSymbolRun(run!!, symbol, 2)
    }

    private fun file(
        symbolRun: DailyMarketDataSymbolRun,
        id: Long?,
        interval: String?
    ): DailyMarketDataExpectedFile {
        val file = DailyMarketDataExpectedFile(
            symbolRun,
            interval,
            "https://data.binance.vision/BTCUSDT-" + interval + "-2026-08-13.zip"
        )
        ReflectionTestUtils.setField(file, "id", id)
        return file
    }

    @kotlin.jvm.JvmRecord
    private data class Fixture(
        val service: DailyKlineSourceReadinessService?,
        val request: DailyKlineSourceCheckRequest?,
        val publicDataClient: BinancePublicDataClient?,
        val checkWriter: DailyKlineSourceCheckWriter?
    )
}
