package wcwdfu.weasel.batch.binance.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver;
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.infra.download.BinanceDownloadedFileCleanupService;
import wcwdfu.weasel.batch.binance.infra.download.BinanceZipDownloader;
import wcwdfu.weasel.batch.binance.infra.download.DownloadedBinanceFile;
import wcwdfu.weasel.batch.binance.ingestion.parsing.BinanceKlineZipParser;
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle;
import wcwdfu.weasel.batch.binance.ingestion.persistence.BinanceKlineCandleWriter;
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineCandleValidator;
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineContinuityGap;
import wcwdfu.weasel.batch.binance.ingestion.validation.BinanceKlineValidationResult;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class BinanceKlineIngestionServiceTest {

    private final BinancePublicDataUrlBuilder urlBuilder = Mockito.mock(BinancePublicDataUrlBuilder.class);
    private final BinanceZipDownloader downloader = Mockito.mock(BinanceZipDownloader.class);
    private final BinanceDownloadedFileCleanupService downloadedFileCleanupService = Mockito.mock(
        BinanceDownloadedFileCleanupService.class
    );
    private final BinanceKlineZipParser parser = Mockito.mock(BinanceKlineZipParser.class);
    private final BinanceKlineCandleValidator candleValidator = Mockito.mock(BinanceKlineCandleValidator.class);
    private final BinanceKlineCandleWriter candleWriter = Mockito.mock(BinanceKlineCandleWriter.class);
    private final BinanceMarketSymbolResolver marketSymbolResolver = Mockito.mock(BinanceMarketSymbolResolver.class);
    private final KlineIntervalRepository intervalRepository = Mockito.mock(KlineIntervalRepository.class);
    private final MarketDataFileRepository dataFileRepository = Mockito.mock(MarketDataFileRepository.class);

    private final BinanceKlineIngestionService service = new BinanceKlineIngestionService(
        urlBuilder,
        downloader,
        downloadedFileCleanupService,
        parser,
        candleValidator,
        candleWriter,
        marketSymbolResolver,
        intervalRepository,
        dataFileRepository,
        Clock.fixed(Instant.parse("2026-08-17T00:00:00Z"), ZoneOffset.UTC)
    );

    @Test
    void failedDownloadShouldMarkFileAsFailedAndSaveIt() {
        MarketDataFile dataFile = dataFile();
        when(intervalRepository.findById("1h")).thenReturn(java.util.Optional.of(interval()));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(any(), eq(dataFile.getSourceUrl())))
            .thenThrow(new IllegalStateException("download failed"));

        assertThatThrownBy(() -> service.ingest(dataFile))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("download failed");

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.FAILED);
        verify(dataFileRepository).save(dataFile);
        verifyNoInteractions(downloadedFileCleanupService);
    }

    @Test
    void pendingFailureShouldReleaseLeaseAndScheduleBoundedRetry() {
        MarketDataFile dataFile = dataFile();
        Instant claimedAt = Instant.parse("2026-08-17T00:00:00Z");
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofHours(1)));
        when(intervalRepository.findById("1h")).thenReturn(java.util.Optional.of(interval()));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(any(), eq(dataFile.getSourceUrl())))
            .thenThrow(new IllegalStateException("download failed"));

        assertThatThrownBy(() -> service.ingest(dataFile, Duration.ofMinutes(30), 3))
            .isInstanceOf(IllegalStateException.class);

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.FAILED);
        assertThat(dataFile.getLeaseUntil()).isNull();
        assertThat(dataFile.getNextAttemptAt()).isEqualTo(claimedAt.plus(Duration.ofMinutes(30)));
        assertThat(dataFile.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void successfulDownloadShouldPersistVerifiedFileMetadata() {
        MarketDataFile dataFile = dataFile();
        Path downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip");
        DownloadedBinanceFile downloadedFile = new DownloadedBinanceFile(
            downloadedPath,
            123L,
            "abc123",
            "SHA-256"
        );
        when(intervalRepository.findById("1h")).thenReturn(java.util.Optional.of(interval()));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(any(), eq(dataFile.getSourceUrl())))
            .thenReturn(downloadedFile);
        when(parser.parse(downloadedPath)).thenReturn(List.of());
        when(candleValidator.validate(any(), anyInt(), eq(List.of())))
            .thenReturn(new BinanceKlineValidationResult(List.of(), 0, List.of()));

        service.ingest(dataFile);

        assertThat(dataFile.getChecksum()).isEqualTo("abc123");
        assertThat(dataFile.getChecksumAlgorithm()).isEqualTo("SHA-256");
        assertThat(dataFile.getFileSizeBytes()).isEqualTo(123L);
        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTED);
        verify(downloadedFileCleanupService).deleteAfterCommit(downloadedFile);
    }

    @Test
    void persistedCandleCountMismatchShouldFailTheFile() {
        MarketDataFile dataFile = dataFile();
        Path downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip");
        ParsedKlineCandle candle = new ParsedKlineCandle(
            Instant.parse("2024-01-01T00:00:00Z"),
            Instant.parse("2024-01-01T00:59:59.999Z"),
            1L,
            2L,
            SourceTimeUnit.MILLISECONDS,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            1L,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE
        );
        when(intervalRepository.findById("1h")).thenReturn(java.util.Optional.of(interval()));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(any(), eq(dataFile.getSourceUrl())))
            .thenReturn(new DownloadedBinanceFile(downloadedPath, 123L, "abc123", "SHA-256"));
        when(parser.parse(downloadedPath)).thenReturn(List.of(candle));
        when(candleValidator.validate(any(), anyInt(), eq(List.of(candle))))
            .thenReturn(new BinanceKlineValidationResult(List.of(candle), 0, List.of()));
        when(candleWriter.upsertAll(any(), eq("1h"), any(), eq(List.of(candle)))).thenReturn(1);
        when(candleWriter.countBySourceFileId(any(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.ingest(dataFile))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("does not match");

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.FAILED);
        verifyNoInteractions(downloadedFileCleanupService);
    }

    @Test
    void exactDuplicateRowsShouldBeCollapsedAndRecordedAsAWarning() {
        MarketDataFile dataFile = dataFile();
        Path downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip");
        ParsedKlineCandle candle = candle();
        when(intervalRepository.findById("1h")).thenReturn(java.util.Optional.of(interval()));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(any(), eq(dataFile.getSourceUrl())))
            .thenReturn(new DownloadedBinanceFile(downloadedPath, 123L, "abc123", "SHA-256"));
        when(parser.parse(downloadedPath)).thenReturn(List.of(candle, candle));
        when(candleValidator.validate(any(), anyInt(), eq(List.of(candle, candle))))
            .thenReturn(new BinanceKlineValidationResult(List.of(candle), 1, List.of(candle.openTime())));
        when(candleWriter.upsertAll(any(), eq("1h"), any(), eq(List.of(candle)))).thenReturn(1);
        when(candleWriter.countBySourceFileId(any(), any(), any())).thenReturn(1);

        BinanceKlineIngestionResult result = service.ingest(dataFile);

        assertThat(result.parsedRowCount()).isEqualTo(2);
        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTED);
        assertThat(dataFile.getRowCount()).isEqualTo(2);
        assertThat(dataFile.getImportedRowCount()).isEqualTo(1);
        assertThat(dataFile.getDeduplicatedRowCount()).isEqualTo(1);
        assertThat(dataFile.getIngestionWarningMessage()).contains("exact duplicate");
        verify(candleWriter).upsertAll(any(), eq("1h"), any(), eq(List.of(candle)));
    }

    @Test
    void alignedSourceGapShouldBeImportedAndRecordedAsAWarning() {
        MarketDataFile dataFile = dataFile();
        Path downloadedPath = Path.of("build/binance-data/spot/monthly/BTCUSDT/1h/2024-01.zip");
        ParsedKlineCandle candle = candle();
        BinanceKlineContinuityGap gap = new BinanceKlineContinuityGap(
            Instant.parse("2024-01-01T01:00:00Z"),
            Instant.parse("2024-01-01T02:00:00Z"),
            1
        );
        when(intervalRepository.findById("1h")).thenReturn(java.util.Optional.of(interval()));
        when(dataFileRepository.saveAndFlush(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dataFileRepository.save(any(MarketDataFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(downloader.download(any(), eq(dataFile.getSourceUrl())))
            .thenReturn(new DownloadedBinanceFile(downloadedPath, 123L, "abc123", "SHA-256"));
        when(parser.parse(downloadedPath)).thenReturn(List.of(candle));
        when(candleValidator.validate(any(), anyInt(), eq(List.of(candle))))
            .thenReturn(new BinanceKlineValidationResult(List.of(candle), 0, List.of(), List.of(gap)));
        when(candleWriter.upsertAll(any(), eq("1h"), any(), eq(List.of(candle)))).thenReturn(1);
        when(candleWriter.countBySourceFileId(any(), any(), any())).thenReturn(1);

        service.ingest(dataFile);

        assertThat(dataFile.getStatus()).isEqualTo(MarketDataFileStatus.IMPORTED);
        assertThat(dataFile.getDeduplicatedRowCount()).isZero();
        assertThat(dataFile.getIngestionWarningMessage())
            .contains("source gap")
            .contains("1 missing interval");
    }

    @Test
    void ingestionServiceShouldNotWrapWholeFileProcessingInRollbackTransaction() throws Exception {
        Method ingestDataFile = BinanceKlineIngestionService.class.getDeclaredMethod("ingest", MarketDataFile.class);

        assertThat(ingestDataFile.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void candleWriterShouldKeepBatchUpsertTransactional() throws Exception {
        Method upsertAll = BinanceKlineCandleWriter.class.getDeclaredMethod(
            "upsertAll",
            Long.class,
            String.class,
            Long.class,
            List.class
        );

        assertThat(upsertAll.isAnnotationPresent(Transactional.class)).isTrue();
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
            MarketDataPeriodType.MONTHLY,
            LocalDate.parse("2024-01-01"),
            "https://data.binance.vision/data/spot/monthly/klines/BTCUSDT/1h/BTCUSDT-1h-2024-01.zip"
        );
    }

    private KlineInterval interval() {
        return new KlineInterval("1h", 60, true);
    }

    private ParsedKlineCandle candle() {
        Instant open = Instant.parse("2024-01-01T00:00:00Z");
        Instant close = Instant.parse("2024-01-01T00:59:59.999Z");
        return new ParsedKlineCandle(
            open,
            close,
            open.toEpochMilli(),
            close.toEpochMilli(),
            SourceTimeUnit.MILLISECONDS,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            1L,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE
        );
    }
}
