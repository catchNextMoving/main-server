package wcwdfu.weasel.batch.binance.recovery.manifest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
@RequiredArgsConstructor
public class HistoricalMonthRecoveryManifestService {

    private static final Logger log = LoggerFactory.getLogger(HistoricalMonthRecoveryManifestService.class);

    private final BinanceHistoricalArchiveClient archiveClient;
    private final HistoricalMonthRecoveryManifestWriter manifestWriter;

    public HistoricalMonthRecoveryManifest prepare(HistoricalMonthRecoveryRequest request) {
        int catalogSymbolCount = 0;
        int monthSourceSymbolCount = 0;
        int createdTaskCount = 0;
        int existingTaskCount = 0;
        int sourceIncompleteTaskCount = 0;
        List<Long> taskIds = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(request.sourceCheckWorkerCount())) {
            for (MarketType marketType : request.marketTypes()) {
                List<String> symbols = resolveSymbols(request, marketType);
                catalogSymbolCount += symbols.size();
                Map<String, Set<String>> availableIntervalsBySymbol = checkMonthlyFiles(
                    executor,
                    request,
                    marketType,
                    symbols
                );
                for (String symbol : symbols) {
                    Set<String> availableIntervals = availableIntervalsBySymbol.getOrDefault(symbol, Set.of());
                    if (availableIntervals.isEmpty()) continue;
                    monthSourceSymbolCount++;
                    String quoteAsset = quoteAsset(symbol, request.quoteAssets());
                    HistoricalMonthRecoveryTaskRegistration registration = manifestWriter.register(
                        request,
                        marketType,
                        symbol,
                        quoteAsset,
                        availableIntervals
                    );
                    if (registration.taskId() == null) continue;
                    taskIds.add(registration.taskId());
                    if (registration.created()) createdTaskCount++;
                    else existingTaskCount++;
                    if (registration.sourceIncomplete()) sourceIncompleteTaskCount++;
                }
            }
        }

        HistoricalMonthRecoveryManifest result = new HistoricalMonthRecoveryManifest(
            List.copyOf(taskIds),
            catalogSymbolCount,
            monthSourceSymbolCount,
            createdTaskCount,
            existingTaskCount,
            sourceIncompleteTaskCount
        );
        log.info(
            "Prepared Binance historical month recovery manifest. targetMonth={}, catalogSymbolCount={}, monthSourceSymbolCount={}, taskCount={}, createdTaskCount={}, existingTaskCount={}, sourceIncompleteTaskCount={}",
            request.targetMonth(),
            result.catalogSymbolCount(),
            result.monthSourceSymbolCount(),
            result.taskIds().size(),
            result.createdTaskCount(),
            result.existingTaskCount(),
            result.sourceIncompleteTaskCount()
        );
        return result;
    }

    private List<String> resolveSymbols(HistoricalMonthRecoveryRequest request, MarketType marketType) {
        Set<String> symbols = request.symbols().isEmpty()
            ? archiveClient.listMonthlyKlineSymbols(marketType)
            : new LinkedHashSet<>(request.symbols());
        var stream = symbols.stream()
            .map(symbol -> symbol.toUpperCase(Locale.ROOT))
            .filter(symbol -> request.quoteAssets().stream().anyMatch(symbol::endsWith))
            .sorted(Comparator.naturalOrder());
        if (request.maxSymbols() != null) stream = stream.limit(request.maxSymbols());
        return stream.toList();
    }

    private Map<String, Set<String>> checkMonthlyFiles(
        ExecutorService executor,
        HistoricalMonthRecoveryRequest request,
        MarketType marketType,
        List<String> symbols
    ) {
        List<Callable<SourceFileCheck>> checks = new ArrayList<>();
        for (String symbol : symbols) {
            for (String interval : BinanceJobProperties.TARGET_INTERVALS) {
                checks.add(() -> new SourceFileCheck(
                    symbol,
                    interval,
                    archiveClient.monthlyKlineZipExists(marketType, symbol, interval, request.targetMonth())
                ));
            }
        }

        Map<String, Set<String>> availableIntervalsBySymbol = new HashMap<>();
        try {
            List<Future<SourceFileCheck>> futures = executor.invokeAll(checks);
            for (Future<SourceFileCheck> future : futures) {
                SourceFileCheck result = future.get();
                if (!result.available()) continue;
                availableIntervalsBySymbol.computeIfAbsent(result.symbol(), ignored -> new HashSet<>())
                    .add(result.interval());
            }
            return availableIntervalsBySymbol;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking monthly Binance source files.", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to check monthly Binance source files.", e.getCause());
        }
    }

    private String quoteAsset(String symbol, List<String> quoteAssets) {
        return quoteAssets.stream()
            .filter(symbol::endsWith)
            .max(Comparator.comparingInt(String::length))
            .orElseThrow(() -> new IllegalArgumentException("Cannot resolve quote asset for symbol: " + symbol));
    }

    private record SourceFileCheck(String symbol, String interval, boolean available) {
    }
}
