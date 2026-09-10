package wcwdfu.weasel.batch.binance.audit.execution;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditMarketResult;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditRequest;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditResult;
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
@RequiredArgsConstructor
public class HistoricalDayAuditService {

    private static final Logger log = LoggerFactory.getLogger(HistoricalDayAuditService.class);

    private final BinanceHistoricalArchiveClient archiveClient;
    private final HistoricalDayCandlePresenceReader candlePresenceReader;

    public HistoricalDayAuditResult audit(HistoricalDayAuditRequest request) {
        Set<HistoricalSymbolKey> databaseSymbols = candlePresenceReader.findPresentSymbols(request.targetDay());
        List<HistoricalDayAuditMarketResult> marketResults = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(request.workerCount())) {
            for (MarketType marketType : request.marketTypes()) {
                Set<String> archiveCatalog = archiveClient.listMonthlyKlineSymbols(marketType).stream()
                    .filter(symbol -> hasQuoteAsset(symbol, request.quoteAssets()))
                    .collect(Collectors.toUnmodifiableSet());
                Set<String> archiveAvailable = findArchiveAvailableSymbols(
                    executor,
                    marketType,
                    archiveCatalog,
                    request
                );
                int databasePresentCount = (int) archiveAvailable.stream()
                    .map(symbol -> new HistoricalSymbolKey(marketType, symbol))
                    .filter(databaseSymbols::contains)
                    .count();
                HistoricalDayAuditMarketResult result = new HistoricalDayAuditMarketResult(
                    marketType,
                    archiveCatalog.size(),
                    archiveAvailable.size(),
                    databasePresentCount,
                    archiveAvailable.size() - databasePresentCount
                );
                marketResults.add(result);
                log.info(
                    "Historical Binance day audit market summary. targetDay={}, marketType={}, archiveCatalogSymbolCount={}, archiveAvailableSymbolCount={}, databasePresentSymbolCount={}, missingSymbolCount={}",
                    request.targetDay(),
                    result.marketType(),
                    result.archiveCatalogSymbolCount(),
                    result.archiveAvailableSymbolCount(),
                    result.databasePresentSymbolCount(),
                    result.missingSymbolCount()
                );
            }
        }

        HistoricalDayAuditResult result = new HistoricalDayAuditResult(request.targetDay(), List.copyOf(marketResults));
        log.info(
            "Historical Binance day audit completed. targetDay={}, archiveCatalogSymbolCount={}, archiveAvailableSymbolCount={}, databasePresentSymbolCount={}, missingSymbolCount={}",
            result.targetDay(),
            result.archiveCatalogSymbolCount(),
            result.archiveAvailableSymbolCount(),
            result.databasePresentSymbolCount(),
            result.missingSymbolCount()
        );
        return result;
    }

    private Set<String> findArchiveAvailableSymbols(
        ExecutorService executor,
        MarketType marketType,
        Set<String> symbols,
        HistoricalDayAuditRequest request
    ) {
        List<Callable<String>> checks = symbols.stream()
            .<Callable<String>>map(symbol -> () -> archiveClient.dailyKlineZipExists(
                marketType,
                symbol,
                request.targetDay()
            ) ? symbol : null)
            .toList();
        try {
            List<Future<String>> futures = executor.invokeAll(checks);
            Set<String> available = new HashSet<>();
            for (Future<String> future : futures) {
                String symbol = future.get();
                if (symbol != null) available.add(symbol);
            }
            return Set.copyOf(available);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while auditing Binance historical symbols.", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to audit Binance historical symbols.", e.getCause());
        }
    }

    private boolean hasQuoteAsset(String symbol, List<String> quoteAssets) {
        String normalized = symbol.toUpperCase(Locale.ROOT);
        return quoteAssets.stream().anyMatch(normalized::endsWith);
    }
}
