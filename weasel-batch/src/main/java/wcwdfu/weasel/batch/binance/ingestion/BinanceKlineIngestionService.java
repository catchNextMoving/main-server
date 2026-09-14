package wcwdfu.weasel.batch.binance.ingestion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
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
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Service
@RequiredArgsConstructor
public class BinanceKlineIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BinanceKlineIngestionService.class);

    private final BinancePublicDataUrlBuilder urlBuilder;
    private final BinanceZipDownloader downloader;
    private final BinanceDownloadedFileCleanupService downloadedFileCleanupService;
    private final BinanceKlineZipParser parser;
    private final BinanceKlineCandleValidator candleValidator;
    private final BinanceKlineCandleWriter candleWriter;
    private final BinanceMarketSymbolResolver marketSymbolResolver;
    private final KlineIntervalRepository intervalRepository;
    private final MarketDataFileRepository dataFileRepository;
    private final Clock clock;

    public BinanceKlineIngestionResult ingest(BinanceKlineIngestionRequest request) {
        findInterval(request.interval());
        MarketSymbol marketSymbol = marketSymbolResolver.findOrCreate(request.marketType(), request.symbol());
        String sourceUrl = urlBuilder.buildKlineZipUrl(request);
        MarketDataFile dataFile = dataFileRepository
            .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                marketSymbol.getId(),
                MarketDataType.KLINES,
                request.interval(),
                request.periodType(),
                request.periodStart()
            )
            .orElseGet(() -> new MarketDataFile(
                marketSymbol,
                MarketDataType.KLINES,
                request.interval(),
                request.periodType(),
                request.periodStart(),
                sourceUrl
            ));

        return ingest(dataFile);
    }

    public BinanceKlineIngestionResult ingest(MarketDataFile dataFile) {
        return ingest(dataFile, null, 0);
    }

    public BinanceKlineIngestionResult ingest(
        MarketDataFile dataFile,
        Duration retryDelay,
        int maxAttempts
    ) {
        BinanceKlineIngestionRequest request = BinanceKlineIngestionRequest.from(dataFile);
        KlineInterval interval = findInterval(request.interval());
        String sourceUrl = dataFile.getSourceUrl();
        log.debug("Starting Binance kline ingestion. sourceUrl={}", sourceUrl);

        try {
            dataFile = dataFileRepository.saveAndFlush(dataFile);
            DownloadedBinanceFile downloadedFile = downloader.download(request, sourceUrl);
            dataFile.markDownloaded(
                downloadedFile.checksum(),
                downloadedFile.checksumAlgorithm(),
                downloadedFile.fileSizeBytes()
            );
            dataFile.markImporting();
            dataFile = dataFileRepository.saveAndFlush(dataFile);

            List<ParsedKlineCandle> parsedCandles = parser.parse(downloadedFile.path());
            BinanceKlineValidationResult validationResult = candleValidator.validate(
                request,
                interval.getDurationMinutes(),
                parsedCandles
            );
            List<ParsedKlineCandle> candles = validationResult.candles();
            String warningMessage = warningMessage(validationResult);
            if (warningMessage != null) log.warn("{} sourceUrl={}", warningMessage, sourceUrl);
            int affectedRows = candleWriter.upsertAll(
                dataFile.getMarketSymbol().getId(),
                request.interval(),
                dataFile.getId(),
                candles
            );
            int persistedRowCount = candleWriter.countBySourceFileId(
                dataFile.getId(), request.periodStartTime(), request.periodEndTime());
            if (persistedRowCount != candles.size()) {
                throw new IllegalStateException(
                    "Persisted Binance candle count does not match the parsed file. parsed=" + candles.size()
                        + ", persisted=" + persistedRowCount
                );
            }

            dataFile.markImported(
                parsedCandles.size(),
                candles.size(),
                validationResult.deduplicatedRowCount(),
                warningMessage
            );
            dataFileRepository.save(dataFile);
            downloadedFileCleanupService.deleteAfterCommit(downloadedFile);
            log.debug(
                "Completed Binance kline ingestion. sourceUrl={}, parsedRowCount={}, importedRowCount={}, affectedRowCount={}, deduplicatedRowCount={}",
                sourceUrl,
                parsedCandles.size(),
                candles.size(),
                affectedRows,
                validationResult.deduplicatedRowCount()
            );
            return new BinanceKlineIngestionResult(sourceUrl, parsedCandles.size(), affectedRows);
        } catch (RuntimeException e) {
            Instant nextAttemptAt = retryDelay != null && dataFile.getAttemptCount() < maxAttempts
                ? Instant.now(clock).plus(retryDelay)
                : null;
            String errorMessage = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            dataFile.markFailed(errorMessage, nextAttemptAt);
            dataFileRepository.save(dataFile);
            log.warn("Failed Binance kline ingestion. sourceUrl={}, error={}", sourceUrl, errorMessage, e);
            throw e;
        }
    }

    private KlineInterval findInterval(String interval) {
        KlineInterval result = intervalRepository.findById(interval)
            .orElseThrow(() -> new IllegalArgumentException("Unsupported kline interval: " + interval));
        if (result.getDurationMinutes() == null) {
            throw new IllegalArgumentException("Calendar candles must be aggregated from stored 1d candles.");
        }
        return result;
    }

    private String warningMessage(BinanceKlineValidationResult validationResult) {
        List<String> warnings = new ArrayList<>();
        if (validationResult.deduplicatedRowCount() > 0) {
            int displayedOpenTimeCount = Math.min(10, validationResult.duplicateOpenTimes().size());
            List<Instant> displayedOpenTimes = validationResult.duplicateOpenTimes().subList(0, displayedOpenTimeCount);
            String omittedSuffix = validationResult.duplicateOpenTimes().size() > displayedOpenTimeCount ? ", ..." : "";
            warnings.add("Collapsed " + validationResult.deduplicatedRowCount()
                + " exact duplicate Binance kline row(s). duplicateOpenTimes=" + displayedOpenTimes + omittedSuffix);
        }
        if (!validationResult.continuityGaps().isEmpty()) {
            int displayedGapCount = Math.min(10, validationResult.continuityGaps().size());
            List<BinanceKlineContinuityGap> displayedGaps = validationResult.continuityGaps()
                .subList(0, displayedGapCount);
            String omittedSuffix = validationResult.continuityGaps().size() > displayedGapCount ? ", ..." : "";
            warnings.add("Accepted " + validationResult.continuityGaps().size()
                + " Binance source gap(s) containing " + validationResult.missingIntervalCount()
                + " missing interval(s). gaps=" + displayedGaps + omittedSuffix);
        }
        return warnings.isEmpty() ? null : String.join(" ", warnings);
    }

}
