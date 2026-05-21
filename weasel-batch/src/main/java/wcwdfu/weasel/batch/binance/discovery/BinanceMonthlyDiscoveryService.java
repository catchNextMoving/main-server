package wcwdfu.weasel.batch.binance.discovery;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyKlineFile;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.batch.binance.infra.BinanceExchangeInfoClient;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataClient;
import wcwdfu.weasel.batch.binance.ingestion.BinanceMarketSymbolResolver;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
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
                "Resolved Binance monthly discovery targets. marketType={}, symbolCount={}, intervalCount={}, quoteAssets={}",
                marketType,
                symbols.size(),
                intervals.size(),
                request.quoteAssets()
            );

            for (BinanceSymbolInfo symbol : symbols) {
                MarketSymbol marketSymbol = marketSymbolResolver.findOrCreate(symbol);
                for (String interval : intervals) {
                    List<BinanceMonthlyKlineFile> files = publicDataClient.listMonthlyKlineFiles(
                        marketType,
                        marketSymbol.getSymbol(),
                        interval
                    );
                    log.info(
                        "Discovered Binance monthly kline listing. marketType={}, symbol={}, interval={}, fileCount={}",
                        marketType,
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
        if (request.symbols().size() == 1 && "ALL".equals(request.symbols().get(0))) {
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
                MarketSymbolStatus.UNKNOWN
            ))
            .toList();
    }

    private List<String> resolveIntervals(BinanceMonthlyDiscoveryRequest request) {
        if (request.intervals().size() == 1 && "TARGET".equalsIgnoreCase(request.intervals().get(0))) {
            return intervalRepository.findByEnabledTrueOrderByDurationMinutesAsc().stream()
                .map(KlineInterval::getCode)
                .toList();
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
