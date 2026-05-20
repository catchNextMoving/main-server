package wcwdfu.weasel.batch.binance.discovery;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyKlineFile;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataClient;
import wcwdfu.weasel.batch.binance.ingestion.BinanceMarketSymbolResolver;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Service
public class BinanceMonthlyDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(BinanceMonthlyDiscoveryService.class);

    private final BinancePublicDataClient publicDataClient;
    private final BinanceMarketSymbolResolver marketSymbolResolver;
    private final KlineIntervalRepository intervalRepository;
    private final MarketDataFileRepository dataFileRepository;

    public BinanceMonthlyDiscoveryService(
        BinancePublicDataClient publicDataClient,
        BinanceMarketSymbolResolver marketSymbolResolver,
        KlineIntervalRepository intervalRepository,
        MarketDataFileRepository dataFileRepository
    ) {
        this.publicDataClient = publicDataClient;
        this.marketSymbolResolver = marketSymbolResolver;
        this.intervalRepository = intervalRepository;
        this.dataFileRepository = dataFileRepository;
    }

    public BinanceMonthlyDiscoveryResult discover(BinanceMonthlyDiscoveryRequest request) {
        int scannedFileCount = 0;
        int createdFileCount = 0;
        int existingFileCount = 0;

        for (String interval : request.intervals()) {
            validateInterval(interval);
        }

        for (String symbol : request.symbols()) {
            MarketSymbol marketSymbol = marketSymbolResolver.findOrCreate(request.marketType(), symbol);
            for (String interval : request.intervals()) {
                List<BinanceMonthlyKlineFile> files = publicDataClient.listMonthlyKlineFiles(
                    request.marketType(),
                    marketSymbol.getSymbol(),
                    interval
                );
                log.info(
                    "Discovered Binance monthly kline listing. marketType={}, symbol={}, interval={}, fileCount={}",
                    request.marketType(),
                    marketSymbol.getSymbol(),
                    interval,
                    files.size()
                );

                for (BinanceMonthlyKlineFile file : files) {
                    scannedFileCount++;
                    boolean exists = dataFileRepository
                        .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                            marketSymbol.getId(),
                            MarketDataType.KLINES,
                            interval,
                            MarketDataPeriodType.MONTHLY,
                            file.periodStart()
                        )
                        .isPresent();

                    if (exists) {
                        existingFileCount++;
                        continue;
                    }

                    dataFileRepository.save(new MarketDataFile(
                        marketSymbol,
                        MarketDataType.KLINES,
                        interval,
                        MarketDataPeriodType.MONTHLY,
                        file.periodStart(),
                        file.sourceUrl()
                    ));
                    createdFileCount++;
                }
            }
        }

        log.info(
            "Completed Binance monthly discovery. scannedFileCount={}, createdFileCount={}, existingFileCount={}",
            scannedFileCount,
            createdFileCount,
            existingFileCount
        );
        return new BinanceMonthlyDiscoveryResult(scannedFileCount, createdFileCount, existingFileCount);
    }

    private void validateInterval(String interval) {
        if (!intervalRepository.existsById(interval)) {
            throw new IllegalArgumentException("Unsupported kline interval: " + interval);
        }
    }
}
