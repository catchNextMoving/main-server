package wcwdfu.weasel.batch.binance.recovery.execution;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;

@Service
@RequiredArgsConstructor
public class HistoricalMonthRecoveryFileService {

    private final MarketDataFileRepository dataFileRepository;
    private final Clock clock;

    public List<Long> fileIds(HistoricalMonthRecoveryTarget target) {
        return files(target).stream().map(MarketDataFile::getId).toList();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public MarketDataFile claim(Long fileId, HistoricalMonthRecoveryRequest request) {
        MarketDataFile dataFile = dataFileRepository.findByIdForUpdate(fileId)
            .orElseThrow(() -> new IllegalArgumentException("Market data file not found: " + fileId));
        Instant now = Instant.now(clock);
        if (dataFile.getStatus() == MarketDataFileStatus.IMPORTED
            || dataFile.getStatus() == MarketDataFileStatus.SKIPPED
            || dataFile.getAttemptCount() >= request.maxIngestionAttempts()) return null;
        if (dataFile.getStatus() == MarketDataFileStatus.IMPORTING
            && dataFile.getLeaseUntil() != null
            && dataFile.getLeaseUntil().isAfter(now)) return null;
        dataFile.markClaimed(now, now.plus(request.ingestionLeaseDuration()));
        return dataFileRepository.saveAndFlush(dataFile);
    }

    public HistoricalMonthRecoveryFileSummary summarize(HistoricalMonthRecoveryTarget target) {
        List<MarketDataFile> files = files(target);
        int importedFileCount = 0;
        int failedFileCount = 0;
        long sourceCandleRowCount = 0;
        for (MarketDataFile file : files) {
            if (file.getStatus() == MarketDataFileStatus.IMPORTED) {
                importedFileCount++;
                if (file.getImportedRowCount() == null) {
                    throw new IllegalStateException("Imported monthly file has no row count: " + file.getId());
                }
                sourceCandleRowCount += file.getImportedRowCount();
            } else if (file.getStatus() == MarketDataFileStatus.FAILED) {
                failedFileCount++;
            }
        }
        return new HistoricalMonthRecoveryFileSummary(
            BinanceJobProperties.TARGET_INTERVALS.size(),
            importedFileCount,
            failedFileCount,
            sourceCandleRowCount
        );
    }

    private List<MarketDataFile> files(HistoricalMonthRecoveryTarget target) {
        return dataFileRepository
            .findAllByMarketSymbolIdAndDataTypeAndPeriodTypeAndPeriodStartAndIntervalInOrderByIdAsc(
                target.marketSymbolId(),
                MarketDataType.KLINES,
                MarketDataPeriodType.MONTHLY,
                target.targetMonth().atDay(1),
                BinanceJobProperties.TARGET_INTERVALS
            );
    }

}
