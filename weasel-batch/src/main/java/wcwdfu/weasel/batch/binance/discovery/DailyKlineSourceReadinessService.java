package wcwdfu.weasel.batch.binance.discovery;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFileAvailability;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckResult;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataClient;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;

@Service
public class DailyKlineSourceReadinessService {

    private static final Logger log = LoggerFactory.getLogger(DailyKlineSourceReadinessService.class);

    private final DailyKlineSourceManifestService manifestService;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final BinancePublicDataClient publicDataClient;
    private final DailyKlineSourceCheckWriter checkWriter;

    public DailyKlineSourceReadinessService(
        DailyKlineSourceManifestService manifestService,
        DailyMarketDataExpectedFileRepository expectedFileRepository,
        BinancePublicDataClient publicDataClient,
        DailyKlineSourceCheckWriter checkWriter
    ) {
        this.manifestService = manifestService;
        this.expectedFileRepository = expectedFileRepository;
        this.publicDataClient = publicDataClient;
        this.checkWriter = checkWriter;
    }

    public DailyKlineSourceCheckResult check(DailyKlineSourceCheckRequest request) {
        DailyMarketDataRun run = manifestService.getOrCreate(request);
        Instant checkedAt = Instant.now();
        if (!run.canCheckSource(checkedAt)) {
            return checkWriter.current(run.getId());
        }

        List<DailyMarketDataExpectedFile> files = expectedFileRepository
            .findAllByDailyRunIdOrderByIdAsc(run.getId());
        List<Callable<FileAvailabilityResult>> tasks = new ArrayList<>();
        for (DailyMarketDataExpectedFile file : files) {
            if (!file.getSymbolRun().canCheckSource(checkedAt)
                || file.getStatus() == DailyMarketDataExpectedFileStatus.READY) {
                continue;
            }
            tasks.add(() -> new FileAvailabilityResult(
                file.getId(),
                publicDataClient.checkDailyKlineFile(
                    file.getMarketSymbol().getMarketType(),
                    file.getMarketSymbol().getSymbol(),
                    file.getInterval(),
                    request.targetDay()
                )
            ));
        }

        if (tasks.isEmpty()) {
            return checkWriter.current(run.getId());
        }

        Map<Long, BinanceKlineFileAvailability> availabilityByFileId = executeChecks(
            tasks,
            request.sourceCheckWorkerCount()
        );
        DailyKlineSourceCheckResult result = checkWriter.record(
            run.getId(),
            availabilityByFileId,
            checkedAt,
            request.sourceCheckRetryInterval()
        );
        log.info(
            "Checked Binance daily kline source readiness. targetDay={}, scopeKey={}, status={}, attempt={}, delayWarningThreshold={}, staleThreshold={}, expectedFileCount={}, readyFileCount={}, missingFileCount={}",
            request.targetDay(),
            request.scopeKey(),
            result.status(),
            result.sourceCheckAttemptCount(),
            result.sourceDelayWarningAttempts(),
            result.sourceStaleAttempts(),
            result.expectedFileCount(),
            result.readyFileCount(),
            result.missingFileCount()
        );
        return result;
    }

    private Map<Long, BinanceKlineFileAvailability> executeChecks(
        List<Callable<FileAvailabilityResult>> tasks,
        int workerCount
    ) {
        try (ExecutorService executor = Executors.newFixedThreadPool(workerCount)) {
            List<Future<FileAvailabilityResult>> futures = executor.invokeAll(tasks);
            Map<Long, BinanceKlineFileAvailability> results = new HashMap<>();
            for (Future<FileAvailabilityResult> future : futures) {
                FileAvailabilityResult result = future.get();
                results.put(result.fileId(), result.availability());
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking Binance daily source readiness.", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to check Binance daily source readiness.", e.getCause());
        }
    }

    private record FileAvailabilityResult(
        Long fileId,
        BinanceKlineFileAvailability availability
    ) {
    }
}
