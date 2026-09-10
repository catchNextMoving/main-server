package wcwdfu.weasel.batch.binance.daily.execution;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;

@Service
@RequiredArgsConstructor
public class DailyMarketDataFileService {

    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final MarketDataFileRepository dataFileRepository;
    private final Clock clock;

    @Transactional
    public DailyPipelineFiles registerExpectedFiles(Long symbolRunId) {
        List<DailyMarketDataExpectedFile> expectedFiles = expectedFileRepository
            .findAllBySymbolRunIdOrderByIdAsc(symbolRunId);
        if (expectedFiles.isEmpty()) {
            throw new IllegalStateException("Daily symbol pipeline manifest is empty. symbolRunId=" + symbolRunId);
        }

        for (DailyMarketDataExpectedFile expectedFile : expectedFiles) {
            if (expectedFile.getStatus() != DailyMarketDataExpectedFileStatus.READY) {
                throw new IllegalStateException("Daily pipeline cannot register a source file that is not ready.");
            }
            MarketDataFile dataFile = expectedFile.getMarketDataFile();
            if (dataFile == null) {
                dataFile = dataFileRepository
                    .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                        expectedFile.getMarketSymbol().getId(),
                        MarketDataType.KLINES,
                        expectedFile.getInterval(),
                        MarketDataPeriodType.DAILY,
                        expectedFile.getDailyRun().getTargetDay()
                    )
                    .orElseGet(() -> dataFileRepository.save(new MarketDataFile(
                        expectedFile.getMarketSymbol(),
                        MarketDataType.KLINES,
                        expectedFile.getInterval(),
                        MarketDataPeriodType.DAILY,
                        expectedFile.getDailyRun().getTargetDay(),
                        expectedFile.getSourceUrl()
                    )));
                if (!expectedFile.getSourceUrl().equals(dataFile.getSourceUrl())) {
                    throw new IllegalStateException("Daily manifest source URL differs from the registered data file.");
                }
                expectedFile.linkMarketDataFile(dataFile);
            }
        }
        expectedFileRepository.saveAll(expectedFiles);
        expectedFileRepository.flush();

        return new DailyPipelineFiles(
            expectedFiles.stream().map(file -> file.getMarketDataFile().getId()).distinct().toList(),
            expectedFiles.stream().map(file -> file.getMarketSymbol().getSymbol()).distinct().sorted().toList()
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public MarketDataFile claimForIngestion(Long dataFileId, DailyMarketDataPipelineRequest request) {
        MarketDataFile dataFile = dataFileRepository.findByIdForUpdate(dataFileId)
            .orElseThrow(() -> new IllegalArgumentException("Market data file not found: " + dataFileId));
        Instant now = Instant.now(clock);

        if (dataFile.getStatus() == MarketDataFileStatus.IMPORTED
            || dataFile.getStatus() == MarketDataFileStatus.SKIPPED) {
            return null;
        }
        if (dataFile.getStatus() == MarketDataFileStatus.IMPORTING
            && dataFile.getLeaseUntil() != null
            && dataFile.getLeaseUntil().isAfter(now)) {
            return null;
        }
        dataFile.markClaimed(now, now.plus(request.ingestionLeaseDuration()));
        return dataFileRepository.saveAndFlush(dataFile);
    }

    public DailyPipelineFileSummary summarize(List<Long> dataFileIds) {
        List<MarketDataFile> files = dataFileRepository.findAllById(dataFileIds);
        int importedCount = (int) files.stream()
            .filter(file -> file.getStatus() == MarketDataFileStatus.IMPORTED)
            .count();
        int failedCount = (int) files.stream()
            .filter(file -> file.getStatus() == MarketDataFileStatus.FAILED)
            .count();
        long sourceCandleRowCount = files.stream()
            .filter(file -> file.getStatus() == MarketDataFileStatus.IMPORTED)
            .mapToLong(file -> {
                if (file.getImportedRowCount() == null) {
                    throw new IllegalStateException("Imported market data file has no imported row count: " + file.getId());
                }
                return file.getImportedRowCount();
            })
            .sum();
        return new DailyPipelineFileSummary(
            dataFileIds.size(),
            importedCount,
            failedCount,
            sourceCandleRowCount
        );
    }
}
