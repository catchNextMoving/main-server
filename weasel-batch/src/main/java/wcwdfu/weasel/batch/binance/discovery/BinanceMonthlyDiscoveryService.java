package wcwdfu.weasel.batch.binance.discovery;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFile;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.batch.binance.infra.BinanceExchangeInfoClient;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataClient;
import wcwdfu.weasel.batch.binance.ingestion.BinanceMarketSymbolResolver;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
public class BinanceMonthlyDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(BinanceMonthlyDiscoveryService.class);

    private final BinanceExchangeInfoClient exchangeInfoClient;
    private final BinancePublicDataClient publicDataClient;
    private final BinanceMarketSymbolResolver marketSymbolResolver;
    private final KlineIntervalRepository intervalRepository;
    private final MarketDataFileRepository dataFileRepository;

    public BinanceMonthlyDiscoveryService(
        BinanceExchangeInfoClient exchangeInfoClient,
        BinancePublicDataClient publicDataClient,
        BinanceMarketSymbolResolver marketSymbolResolver,
        KlineIntervalRepository intervalRepository,
        MarketDataFileRepository dataFileRepository
    ) {
        this.exchangeInfoClient = exchangeInfoClient;
        this.publicDataClient = publicDataClient;
        this.marketSymbolResolver = marketSymbolResolver;
        this.intervalRepository = intervalRepository;
        this.dataFileRepository = dataFileRepository;
    }

    public BinanceMonthlyDiscoveryResult discover(BinanceMonthlyDiscoveryRequest request) {
        int scannedFileCount = 0;
        int createdFileCount = 0;
        int existingFileCount = 0;

        List<String> intervals = resolveIntervals(request);

        for (MarketType marketType : request.marketTypes()) {
            List<BinanceSymbolInfo> symbols = resolveSymbols(request, marketType);
            log.info(
                "Resolved Binance kline discovery targets. marketType={}, symbolCount={}, intervalCount={}, quoteAssets={}, periodType={}, startMonth={}, endMonth={}, startDay={}, endDay={}",
                marketType,
                symbols.size(),
                intervals.size(),
                request.quoteAssets(),
                request.periodType(),
                request.startMonth(),
                request.endMonth(),
                request.startDay(),
                request.endDay()
            );

            for (BinanceSymbolInfo symbol : symbols) {
                MarketSymbol marketSymbol = marketSymbolResolver.findOrCreate(symbol);
                for (String interval : intervals) {
                    List<BinanceKlineFile> files = publicDataClient.listKlineFiles(
                        marketType,
                        marketSymbol.getSymbol(),
                        interval,
                        request.periodFilter()
                    );
                    log.info(
                        "Discovered Binance kline listing. marketType={}, symbol={}, interval={}, periodType={}, fileCount={}",
                        marketType,
                        marketSymbol.getSymbol(),
                        interval,
                        request.periodType(),
                        files.size()
                    );

                    for (BinanceKlineFile file : files) {
                        scannedFileCount++;
                        boolean exists = dataFileRepository
                            .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                                marketSymbol.getId(),
                                MarketDataType.KLINES,
                                interval,
                                request.periodType(),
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
                            request.periodType(),
                            file.periodStart(),
                            file.sourceUrl()
                        ));
                        createdFileCount++;
                    }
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

    private List<BinanceSymbolInfo> resolveSymbols(BinanceMonthlyDiscoveryRequest request, MarketType marketType) {
        if (request.symbols().size() == 1 && BinanceJobProperties.ALL_SYMBOLS.equals(request.symbols().get(0))) {
            List<BinanceSymbolInfo> symbols = exchangeInfoClient.listTradingSymbols(marketType, request.quoteAssets());
            if (request.maxSymbols() == null) {
                return symbols;
            }
            return symbols.stream()
                .limit(request.maxSymbols())
                .toList();
        }
        return request.symbols().stream()
            .map(symbol -> new BinanceSymbolInfo(
                marketType,
                symbol,
                null,
                null,
                MarketSymbolStatus.UNKNOWN,
                null,
                null,
                null
            ))
            .toList();
    }

    private List<String> resolveIntervals(BinanceMonthlyDiscoveryRequest request) {
        if (
            request.intervals().size() == 1
                && BinanceJobProperties.TARGET_INTERVALS_TOKEN.equalsIgnoreCase(request.intervals().get(0))
        ) {
            return BinanceJobProperties.TARGET_INTERVALS;
        }

        List<String> intervals = new ArrayList<>();
        for (String interval : request.intervals()) {
            if (!intervalRepository.existsById(interval)) {
                throw new IllegalArgumentException("Unsupported kline interval: " + interval);
            }
            intervals.add(interval);
        }
        return intervals;
    }
}
