package wcwdfu.weasel.batch.binance.discovery;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineFileAvailability;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckResult;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;

@Component
public class DailyKlineSourceCheckWriter {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;

    public DailyKlineSourceCheckWriter(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataExpectedFileRepository expectedFileRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository
    ) {
        this.runRepository = runRepository;
        this.expectedFileRepository = expectedFileRepository;
        this.symbolRunRepository = symbolRunRepository;
    }

    @Transactional
    public DailyKlineSourceCheckResult record(
        Long runId,
        Map<Long, BinanceKlineFileAvailability> availabilityByFileId,
        Instant checkedAt,
        Duration retryInterval
    ) {
        DailyMarketDataRun run = runRepository.findByIdForUpdate(runId)
            .orElseThrow(() -> new IllegalArgumentException("Daily market data run not found: " + runId));
        List<DailyMarketDataExpectedFile> expectedFiles = expectedFileRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        if (!run.canCheckSource(checkedAt)) {
            return result(run, expectedFiles);
        }
        for (DailyMarketDataExpectedFile expectedFile : expectedFiles) {
            BinanceKlineFileAvailability availability = availabilityByFileId.get(expectedFile.getId());
            if (availability != null) {
                expectedFile.recordAvailability(
                    availability.zipAvailable(),
                    availability.checksumAvailable(),
                    checkedAt
                );
            }
        }

        int readyCount = (int) expectedFiles.stream()
            .filter(file -> file.getStatus() == DailyMarketDataExpectedFileStatus.READY)
            .count();
        boolean publicationDetected = availabilityByFileId.values().stream()
            .anyMatch(availability -> availability.zipAvailable() || availability.checksumAvailable());
        run.recordSourceCheck(readyCount, publicationDetected, checkedAt, retryInterval);
        Map<DailyMarketDataSymbolRun, List<DailyMarketDataExpectedFile>> filesBySymbolRun = expectedFiles.stream()
            .collect(Collectors.groupingBy(DailyMarketDataExpectedFile::getSymbolRun));
        for (Map.Entry<DailyMarketDataSymbolRun, List<DailyMarketDataExpectedFile>> entry : filesBySymbolRun.entrySet()) {
            DailyMarketDataSymbolRun symbolRun = entry.getKey();
            if (!symbolRun.canCheckSource(checkedAt)) {
                continue;
            }
            int symbolReadyCount = (int) entry.getValue().stream()
                .filter(file -> file.getStatus() == DailyMarketDataExpectedFileStatus.READY)
                .count();
            symbolRun.recordSourceCheck(
                symbolReadyCount,
                run.getSourceCheckAttemptCount(),
                run.getSourcePublicationStartedAt() != null,
                run.getSourceDelayWarningAttempts(),
                run.getSourceStaleAttempts(),
                checkedAt,
                run.getNextSourceCheckAt()
            );
        }
        summarizeRun(run, List.copyOf(filesBySymbolRun.keySet()), checkedAt);
        expectedFileRepository.saveAll(expectedFiles);
        symbolRunRepository.saveAll(filesBySymbolRun.keySet());
        runRepository.save(run);
        return result(run, expectedFiles);
    }

    private void summarizeRun(
        DailyMarketDataRun run,
        List<DailyMarketDataSymbolRun> symbolRuns,
        Instant summarizedAt
    ) {
        run.summarizeSymbolRuns(DailyMarketDataSymbolRunSummary.from(symbolRuns), summarizedAt);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public DailyKlineSourceCheckResult current(Long runId) {
        DailyMarketDataRun run = runRepository.findById(runId)
            .orElseThrow(() -> new IllegalArgumentException("Daily market data run not found: " + runId));
        List<DailyMarketDataExpectedFile> expectedFiles = expectedFileRepository
            .findAllByDailyRunIdOrderByIdAsc(runId);
        return result(run, expectedFiles);
    }

    private DailyKlineSourceCheckResult result(
        DailyMarketDataRun run,
        List<DailyMarketDataExpectedFile> expectedFiles
    ) {
        List<String> missingFiles = expectedFiles.stream()
            .filter(file -> file.getStatus() != DailyMarketDataExpectedFileStatus.READY)
            .limit(100)
            .map(file -> "%s:%s:%s:%s".formatted(
                file.getMarketSymbol().getMarketType().name(),
                file.getMarketSymbol().getSymbol(),
                file.getInterval(),
                file.getStatus()
            ))
            .toList();
        return new DailyKlineSourceCheckResult(
            run.getId(),
            run.getStatus(),
            run.getSourceCheckAttemptCount(),
            run.getSourceDelayWarningAttempts(),
            run.getSourceStaleAttempts(),
            run.getExpectedFileCount(),
            run.getReadyFileCount(),
            run.getMissingFileCount(),
            missingFiles
        );
    }
}
