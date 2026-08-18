package wcwdfu.weasel.batch.binance.discovery;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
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
@RequiredArgsConstructor
public class DailyKlineSourceReadinessService {

    private static final Logger log = LoggerFactory.getLogger(DailyKlineSourceReadinessService.class);

    private final DailyKlineSourceManifestService manifestService;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final BinancePublicDataClient publicDataClient;
    private final DailyKlineSourceCheckWriter checkWriter;
    private final Clock clock;

    public DailyKlineSourceCheckResult check(DailyKlineSourceCheckRequest request) {
        DailyMarketDataRun run = manifestService.getOrCreate(request);
        Instant checkedAt = Instant.now(clock);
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
            tasks.add(() -> checkFile(
                file.getId(),
                () -> publicDataClient.checkDailyKlineFile(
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

        FileCheckResults fileCheckResults = executeChecks(
            tasks,
            request.sourceCheckWorkerCount()
        );
        DailyKlineSourceCheckResult result = checkWriter.record(
            run.getId(),
            fileCheckResults.availabilityByFileId(),
            fileCheckResults.checkErrorsByFileId(),
            checkedAt,
            request.sourceCheckRetryInterval()
        );
        log.info(
            "Checked Binance daily kline source readiness. targetDay={}, scopeKey={}, status={}, attempt={}, delayWarningThreshold={}, staleThreshold={}, expectedFileCount={}, readyFileCount={}, missingFileCount={}, checkErrorFileCount={}",
            request.targetDay(),
            request.scopeKey(),
            result.status(),
            result.sourceCheckAttemptCount(),
            result.sourceDelayWarningAttempts(),
            result.sourceStaleAttempts(),
            result.expectedFileCount(),
            result.readyFileCount(),
            result.missingFileCount(),
            result.checkErrorFileCount()
        );
        return result;
    }

    private FileAvailabilityResult checkFile(
        Long fileId,
        Supplier<BinanceKlineFileAvailability> check
    ) {
        try {
            BinanceKlineFileAvailability availability = Objects.requireNonNull(
                check.get(),
                "Binance source check returned null availability."
            );
            return new FileAvailabilityResult(fileId, availability, null);
        } catch (RuntimeException e) {
            String message = e.getMessage() == null || e.getMessage().isBlank()
                ? e.getClass().getSimpleName()
                : e.getClass().getSimpleName() + ": " + e.getMessage();
            return new FileAvailabilityResult(fileId, null, message);
        }
    }

    private FileCheckResults executeChecks(
        List<Callable<FileAvailabilityResult>> tasks,
        int workerCount
    ) {
        try (ExecutorService executor = Executors.newFixedThreadPool(workerCount)) {
            List<Future<FileAvailabilityResult>> futures = executor.invokeAll(tasks);
            Map<Long, BinanceKlineFileAvailability> availabilityByFileId = new HashMap<>();
            Map<Long, String> checkErrorsByFileId = new HashMap<>();
            for (Future<FileAvailabilityResult> future : futures) {
                FileAvailabilityResult result = future.get();
                if (result.availability() != null) {
                    availabilityByFileId.put(result.fileId(), result.availability());
                } else {
                    checkErrorsByFileId.put(result.fileId(), result.checkErrorMessage());
                }
            }
            return new FileCheckResults(availabilityByFileId, checkErrorsByFileId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking Binance daily source readiness.", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to check Binance daily source readiness.", e.getCause());
        }
    }

    private record FileAvailabilityResult(
        Long fileId,
        BinanceKlineFileAvailability availability,
        String checkErrorMessage
    ) {
    }

    private record FileCheckResults(
        Map<Long, BinanceKlineFileAvailability> availabilityByFileId,
        Map<Long, String> checkErrorsByFileId
    ) {
    }
}
