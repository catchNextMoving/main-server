package wcwdfu.weasel.batch.binance.ingestion

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder
import wcwdfu.weasel.batch.binance.infra.download.BinanceDownloadedFileCleanupService
import wcwdfu.weasel.batch.binance.infra.download.BinanceZipDownloader
import wcwdfu.weasel.batch.binance.infra.download.DownloadedBinanceFile
import wcwdfu.weasel.batch.binance.ingestion.parsing.BinanceKlineZipParser
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle
import wcwdfu.weasel.batch.binance.ingestion.persistence.BinanceKlineCandleWriter
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineCandleValidator
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineContinuityGap
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineValidationResult
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.lang.reflect.Method
import java.math.BigDecimal
import java.nio.file.Path
import java.time.*
import java.util.*

class BinanceKlineIngestionServiceTest {
    private val urlBuilder: BinancePublicDataUrlBuilder? =
        Mockito.mock<BinancePublicDataUrlBuilder>(BinancePublicDataUrlBuilder::class.java)
    private val downloader: BinanceZipDownloader = Mockito.mock<BinanceZipDownloader>(BinanceZipDownloader::class.java)
    private val downloadedFileCleanupService: BinanceDownloadedFileCleanupService? =
        Mockito.mock<BinanceDownloadedFileCleanupService>(
            BinanceDownloadedFileCleanupService::class.java
        )
    private val parser: BinanceKlineZipParser = Mockito.mock<BinanceKlineZipParser>(BinanceKlineZipParser::class.java)
    private val candleValidator: BinanceKlineCandleValidator =
        Mockito.mock<BinanceKlineCandleValidator>(BinanceKlineCandleValidator::class.java)
    private val candleWriter: BinanceKlineCandleWriter =
        Mockito.mock<BinanceKlineCandleWriter>(BinanceKlineCandleWriter::class.java)
    private val marketSymbolResolver: BinanceMarketSymbolResolver? =
        Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java)
    private val intervalRepository: KlineIntervalRepository = Mockito.mock<KlineIntervalRepository>(
        KlineIntervalRepository::class.java
    )
    private val dataFileRepository: MarketDataFileRepository = Mockito.mock<MarketDataFileRepository>(
        MarketDataFileRepository::class.java
    )

    private val service = BinanceKlineIngestionService(
        urlBuilder!!,
        downloader,
        downloadedFileCleanupService!!,
        parser,
        candleValidator,
        candleWriter,
        marketSymbolResolver!!,
        intervalRepository,
        dataFileRepository,
        Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
    )

    @Test
    fun failedDownloadShouldMarkFileAsFailedAndSaveIt() {
        val dataFile = dataFile()
        org.mockito.kotlin.whenever(intervalRepository.findById("1h"))
            .thenReturn(Optional.of<KlineInterval>(interval()))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            dataFileRepository.save<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            downloader.download(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                org.mockito.kotlin.eq(dataFile.sourceUrl)
            )
        )
            .thenThrow(IllegalStateException("download failed"))

        Assertions.assertThatThrownBy(ThrowingCallable { service.ingest(dataFile) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("download failed")

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.FAILED)
        Mockito.verify<MarketDataFileRepository>(dataFileRepository).save<MarketDataFile>(dataFile)
        Mockito.verifyNoInteractions(downloadedFileCleanupService)
    }

    @Test
    fun pendingFailureShouldReleaseLeaseAndScheduleBoundedRetry() {
        val dataFile = dataFile()
        val claimedAt = Instant.parse("2026-08-17T00:00:00Z")
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)))
        org.mockito.kotlin.whenever(intervalRepository.findById("1h"))
            .thenReturn(Optional.of<KlineInterval>(interval()))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            dataFileRepository.save<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            downloader.download(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                org.mockito.kotlin.eq(dataFile.sourceUrl)
            )
        )
            .thenThrow(IllegalStateException("download failed"))

        Assertions.assertThatThrownBy(ThrowingCallable { service.ingest(dataFile, Duration.ofMinutes(30), 3) })
            .isInstanceOf(IllegalStateException::class.java)

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.FAILED)
        Assertions.assertThat(dataFile.leaseUntil).isNull()
        Assertions.assertThat(dataFile.nextAttemptAt).isEqualTo(claimedAt.plus(Duration.ofMinutes(30)))
        Assertions.assertThat(dataFile.attemptCount).isEqualTo(1)
    }

    @Test
    fun successfulDownloadShouldPersistVerifiedFileMetadata() {
        val dataFile = dataFile()
        val downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip")
        val downloadedFile = DownloadedBinanceFile(
            downloadedPath,
            123L,
            "abc123",
            "SHA-256"
        )
        org.mockito.kotlin.whenever(intervalRepository.findById("1h"))
            .thenReturn(Optional.of<KlineInterval>(interval()))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            dataFileRepository.save<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            downloader.download(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                org.mockito.kotlin.eq(dataFile.sourceUrl)
            )
        )
            .thenReturn(downloadedFile)
        org.mockito.kotlin.whenever(parser.parse(downloadedPath))
            .thenReturn(mutableListOf<ParsedKlineCandle>())
        org.mockito.kotlin.whenever(
            candleValidator.validate(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                ArgumentMatchers.anyInt(),
                org.mockito.kotlin.eq(mutableListOf<ParsedKlineCandle>())
            )
        )
            .thenReturn(BinanceKlineValidationResult(mutableListOf<ParsedKlineCandle>(), 0, mutableListOf<Instant>()))

        service.ingest(dataFile)

        Assertions.assertThat(dataFile.checksum).isEqualTo("abc123")
        Assertions.assertThat(dataFile.checksumAlgorithm).isEqualTo("SHA-256")
        Assertions.assertThat(dataFile.fileSizeBytes).isEqualTo(123L)
        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTED)
        Mockito.verify<BinanceDownloadedFileCleanupService>(downloadedFileCleanupService)
            .deleteAfterCommit(downloadedFile)
    }

    @Test
    fun persistedCandleCountMismatchShouldFailTheFile() {
        val dataFile = dataFile()
        val downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip")
        val candle = ParsedKlineCandle(
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-01-01T00:59:59.999Z"),
            1L,
            2L,
            SourceTimeUnit.MILLISECONDS,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            1L,
            BigDecimal.ONE,
            BigDecimal.ONE
        )
        org.mockito.kotlin.whenever(intervalRepository.findById("1h"))
            .thenReturn(Optional.of<KlineInterval>(interval()))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            dataFileRepository.save<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            downloader.download(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                org.mockito.kotlin.eq(dataFile.sourceUrl)
            )
        )
            .thenReturn(DownloadedBinanceFile(downloadedPath, 123L, "abc123", "SHA-256"))
        org.mockito.kotlin.whenever(parser.parse(downloadedPath))
            .thenReturn(java.util.List.of<ParsedKlineCandle>(candle))
        org.mockito.kotlin.whenever(
            candleValidator.validate(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                ArgumentMatchers.anyInt(),
                org.mockito.kotlin.eq(
                    java.util.List.of<ParsedKlineCandle>(candle)
                )
            )
        )
            .thenReturn(BinanceKlineValidationResult(java.util.List.of<ParsedKlineCandle>(candle), 0, mutableListOf<Instant>()))
        org.mockito.kotlin.whenever(
            candleWriter.upsertAll(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.eq("1h"),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.eq(
                    java.util.List.of<ParsedKlineCandle>(candle)
                )
            )
        ).thenReturn(1)
        org.mockito.kotlin.whenever(
            candleWriter.countBySourceFileId(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(0)

        Assertions.assertThatThrownBy(ThrowingCallable { service.ingest(dataFile) })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("does not match")

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.FAILED)
        Mockito.verifyNoInteractions(downloadedFileCleanupService)
    }

    @Test
    fun exactDuplicateRowsShouldBeCollapsedAndRecordedAsAWarning() {
        val dataFile = dataFile()
        val downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip")
        val candle = candle()
        org.mockito.kotlin.whenever(intervalRepository.findById("1h"))
            .thenReturn(Optional.of<KlineInterval>(interval()))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            dataFileRepository.save<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            downloader.download(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                org.mockito.kotlin.eq(dataFile.sourceUrl)
            )
        )
            .thenReturn(DownloadedBinanceFile(downloadedPath, 123L, "abc123", "SHA-256"))
        org.mockito.kotlin.whenever(parser.parse(downloadedPath))
            .thenReturn(java.util.List.of<ParsedKlineCandle>(candle, candle))
        org.mockito.kotlin.whenever(
            candleValidator.validate(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                ArgumentMatchers.anyInt(),
                org.mockito.kotlin.eq(
                    java.util.List.of<ParsedKlineCandle>(candle, candle)
                )
            )
        )
            .thenReturn(
                BinanceKlineValidationResult(
                    java.util.List.of<ParsedKlineCandle>(candle),
                    1,
                    java.util.List.of<Instant>(candle.openTime)
                )
            )
        org.mockito.kotlin.whenever(
            candleWriter.upsertAll(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.eq("1h"),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.eq(
                    java.util.List.of<ParsedKlineCandle>(candle)
                )
            )
        ).thenReturn(1)
        org.mockito.kotlin.whenever(
            candleWriter.countBySourceFileId(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(1)

        val result = service.ingest(dataFile)

        Assertions.assertThat(result.parsedRowCount).isEqualTo(2)
        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTED)
        Assertions.assertThat(dataFile.rowCount).isEqualTo(2)
        Assertions.assertThat(dataFile.importedRowCount).isEqualTo(1)
        Assertions.assertThat(dataFile.deduplicatedRowCount).isEqualTo(1)
        Assertions.assertThat(dataFile.ingestionWarningMessage).contains("exact duplicate")
        Mockito.verify<BinanceKlineCandleWriter>(candleWriter).upsertAll(
            org.mockito.kotlin.anyOrNull<Long>(),
            org.mockito.kotlin.eq("1h"),
            org.mockito.kotlin.anyOrNull<Long>(),
            org.mockito.kotlin.eq(
                java.util.List.of<ParsedKlineCandle>(candle)
            )
        )
    }

    @Test
    fun alignedSourceGapShouldBeImportedAndRecordedAsAWarning() {
        val dataFile = dataFile()
        val downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip")
        val candle = candle()
        val gap = BinanceKlineContinuityGap(
            Instant.parse("2024-01-01T01:00:00Z"),
            Instant.parse("2024-01-01T02:00:00Z"),
            1
        )
        org.mockito.kotlin.whenever(intervalRepository.findById("1h"))
            .thenReturn(Optional.of<KlineInterval>(interval()))
        org.mockito.kotlin.whenever(
            dataFileRepository.saveAndFlush<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            dataFileRepository.save<MarketDataFile>(
                org.mockito.kotlin.any<MarketDataFile>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            downloader.download(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                org.mockito.kotlin.eq(dataFile.sourceUrl)
            )
        )
            .thenReturn(DownloadedBinanceFile(downloadedPath, 123L, "abc123", "SHA-256"))
        org.mockito.kotlin.whenever(parser.parse(downloadedPath))
            .thenReturn(java.util.List.of<ParsedKlineCandle>(candle))
        org.mockito.kotlin.whenever(
            candleValidator.validate(
                org.mockito.kotlin.anyOrNull<BinanceKlineIngestionRequest>(),
                ArgumentMatchers.anyInt(),
                org.mockito.kotlin.eq(
                    java.util.List.of<ParsedKlineCandle>(candle)
                )
            )
        )
            .thenReturn(
                BinanceKlineValidationResult(
                    java.util.List.of<ParsedKlineCandle>(candle),
                    0,
                    mutableListOf<Instant>(),
                    java.util.List.of<BinanceKlineContinuityGap>(gap)
                )
            )
        org.mockito.kotlin.whenever(
            candleWriter.upsertAll(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.eq("1h"),
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.eq(
                    java.util.List.of<ParsedKlineCandle>(candle)
                )
            )
        ).thenReturn(1)
        org.mockito.kotlin.whenever(
            candleWriter.countBySourceFileId(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        ).thenReturn(1)

        service.ingest(dataFile)

        Assertions.assertThat<MarketDataFileStatus?>(dataFile.status).isEqualTo(MarketDataFileStatus.IMPORTED)
        Assertions.assertThat(dataFile.deduplicatedRowCount).isZero()
        Assertions.assertThat(dataFile.ingestionWarningMessage)
            .contains("source gap")
            .contains("1 missing interval")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun ingestionServiceShouldNotWrapWholeFileProcessingInRollbackTransaction() {
        val ingestDataFile: Method =
            BinanceKlineIngestionService::class.java.getDeclaredMethod("ingest", MarketDataFile::class.java)

        Assertions.assertThat(ingestDataFile.isAnnotationPresent(Transactional::class.java)).isFalse()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun candleWriterShouldKeepBatchUpsertTransactional() {
        val upsertAll: Method = BinanceKlineCandleWriter::class.java.getDeclaredMethod(
            "upsertAll",
            Long::class.javaObjectType,
            String::class.java,
            Long::class.javaObjectType,
            MutableList::class.java
        )

        Assertions.assertThat(upsertAll.isAnnotationPresent(Transactional::class.java)).isTrue()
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
            MarketDataPeriodType.MONTHLY,
            LocalDate.parse("2024-01-01"),
            "https://data.binance.vision/data/spot/monthly/klines/BTCUSDT/1h/BTCUSDT-1h-2024-01.zip"
        )
    }

    private fun interval(): KlineInterval { return KlineInterval("1h", 60, true) }

    private fun candle(): ParsedKlineCandle {
        val open = Instant.parse("2024-01-01T00:00:00Z")
        val close = Instant.parse("2024-01-01T00:59:59.999Z")
        return ParsedKlineCandle(
            open,
            close,
            open.toEpochMilli(),
            close.toEpochMilli(),
            SourceTimeUnit.MILLISECONDS,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ONE,
            1L,
            BigDecimal.ONE,
            BigDecimal.ONE
        )
    }
}
