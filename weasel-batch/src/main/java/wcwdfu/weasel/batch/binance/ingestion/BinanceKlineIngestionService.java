package wcwdfu.weasel.batch.binance.ingestion;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.infra.BinanceZipDownloader;
import wcwdfu.weasel.batch.binance.infra.DownloadedBinanceFile;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Service
public class BinanceKlineIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BinanceKlineIngestionService.class);

    private final BinancePublicDataUrlBuilder urlBuilder;
    private final BinanceZipDownloader downloader;
    private final BinanceKlineZipParser parser;
    private final BinanceKlineCandleWriter candleWriter;
    private final KlineCandlePartitionManager partitionManager;
    private final BinanceMarketSymbolResolver marketSymbolResolver;
    private final KlineIntervalRepository intervalRepository;
    private final MarketDataFileRepository dataFileRepository;

    public BinanceKlineIngestionService(
        BinancePublicDataUrlBuilder urlBuilder,
        BinanceZipDownloader downloader,
        BinanceKlineZipParser parser,
        BinanceKlineCandleWriter candleWriter,
        KlineCandlePartitionManager partitionManager,
        BinanceMarketSymbolResolver marketSymbolResolver,
        KlineIntervalRepository intervalRepository,
        MarketDataFileRepository dataFileRepository
    ) {
        this.urlBuilder = urlBuilder;
        this.downloader = downloader;
        this.parser = parser;
        this.candleWriter = candleWriter;
        this.partitionManager = partitionManager;
        this.marketSymbolResolver = marketSymbolResolver;
        this.intervalRepository = intervalRepository;
        this.dataFileRepository = dataFileRepository;
    }

    public BinanceKlineIngestionResult ingest(BinanceKlineIngestionRequest request) {
        validateInterval(request.interval());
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
        BinanceKlineIngestionRequest request = BinanceKlineIngestionRequest.from(dataFile);
        validateInterval(request.interval());
        String sourceUrl = dataFile.getSourceUrl();
        log.info("Starting Binance kline ingestion. sourceUrl={}", sourceUrl);

        try {
            dataFile = dataFileRepository.saveAndFlush(dataFile);
            DownloadedBinanceFile downloadedFile = downloader.download(sourceUrl);
            dataFile.markDownloaded(downloadedFile.path().toString(), null, null, downloadedFile.fileSizeBytes());
            dataFile.markImporting();
            dataFile = dataFileRepository.saveAndFlush(dataFile);

            List<ParsedKlineCandle> candles = parser.parse(downloadedFile.path());
            partitionManager.ensureMonthlyPartitions(candles);
            int affectedRows = candleWriter.upsertAll(
                dataFile.getMarketSymbol().getId(),
                request.interval(),
                dataFile.getId(),
                candles
            );

            dataFile.markImported(candles.size(), affectedRows);
            dataFileRepository.save(dataFile);
            log.info(
                "Completed Binance kline ingestion. sourceUrl={}, parsedRowCount={}, affectedRowCount={}",
                sourceUrl,
                candles.size(),
                affectedRows
            );
            return new BinanceKlineIngestionResult(sourceUrl, candles.size(), affectedRows);
        } catch (RuntimeException e) {
            dataFile.markFailed(e.getMessage());
            dataFileRepository.save(dataFile);
            log.warn("Failed Binance kline ingestion. sourceUrl={}, error={}", sourceUrl, e.getMessage());
            throw e;
        }
    }

    private void validateInterval(String interval) {
        if (!intervalRepository.existsById(interval)) {
            throw new IllegalArgumentException("Unsupported kline interval: " + interval);
        }
    }

}
