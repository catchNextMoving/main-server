package wcwdfu.weasel.batch.binance.service;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.infra.BinanceZipDownloader;
import wcwdfu.weasel.batch.binance.infra.DownloadedBinanceFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;

@Service
public class BinanceKlineIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BinanceKlineIngestionService.class);

    private final BinancePublicDataUrlBuilder urlBuilder;
    private final BinanceZipDownloader downloader;
    private final BinanceKlineZipParser parser;
    private final BinanceKlineCandleWriter candleWriter;
    private final MarketDataFileRepository dataFileRepository;

    public BinanceKlineIngestionService(
        BinancePublicDataUrlBuilder urlBuilder,
        BinanceZipDownloader downloader,
        BinanceKlineZipParser parser,
        BinanceKlineCandleWriter candleWriter,
        MarketDataFileRepository dataFileRepository
    ) {
        this.urlBuilder = urlBuilder;
        this.downloader = downloader;
        this.parser = parser;
        this.candleWriter = candleWriter;
        this.dataFileRepository = dataFileRepository;
    }

    public BinanceKlineIngestionResult ingest(BinanceKlineIngestionRequest request) {
        String sourceUrl = urlBuilder.buildKlineZipUrl(request);
        log.info("Starting Binance kline ingestion. sourceUrl={}", sourceUrl);
        MarketDataFile dataFile = dataFileRepository
            .findByExchangeAndMarketTypeAndDataTypeAndSymbolAndIntervalAndPeriodTypeAndPeriodStart(
                Exchange.BINANCE,
                request.marketType(),
                MarketDataType.KLINES,
                request.symbol(),
                request.interval(),
                request.periodType(),
                request.periodStart()
            )
            .orElseGet(() -> new MarketDataFile(
                Exchange.BINANCE,
                request.marketType(),
                MarketDataType.KLINES,
                request.symbol(),
                request.interval(),
                request.periodType(),
                request.periodStart(),
                sourceUrl
            ));

        try {
            dataFile = dataFileRepository.saveAndFlush(dataFile);
            DownloadedBinanceFile downloadedFile = downloader.download(sourceUrl);
            dataFile.markDownloaded(downloadedFile.path().toString(), null, null, downloadedFile.fileSizeBytes());
            dataFile.markImporting();
            dataFile = dataFileRepository.saveAndFlush(dataFile);

            List<ParsedKlineCandle> candles = parser.parse(downloadedFile.path());
            int affectedRows = candleWriter.upsertAll(
                Exchange.BINANCE,
                request.marketType(),
                request.symbol(),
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
}
