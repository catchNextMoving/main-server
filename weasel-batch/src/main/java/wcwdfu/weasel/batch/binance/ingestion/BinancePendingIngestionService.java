package wcwdfu.weasel.batch.binance.ingestion;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionResult;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;

@Service
public class BinancePendingIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BinancePendingIngestionService.class);

    private final BinancePendingFileClaimService fileClaimService;
    private final KlineIntervalRepository intervalRepository;
    private final BinanceKlineIngestionService ingestionService;

    public BinancePendingIngestionService(
        BinancePendingFileClaimService fileClaimService,
        KlineIntervalRepository intervalRepository,
        BinanceKlineIngestionService ingestionService
    ) {
        this.fileClaimService = fileClaimService;
        this.intervalRepository = intervalRepository;
        this.ingestionService = ingestionService;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public BinancePendingIngestionResult ingest(BinancePendingIngestionRequest request) {
        List<String> intervals = resolveIntervals(request.intervals());

        int selectedFileCount = 0;
        int importedFileCount = 0;
        int failedFileCount = 0;
        int parsedRowCount = 0;
        int affectedRowCount = 0;

        while (selectedFileCount < request.limit()) {
            int claimLimit = Math.min(request.claimSize(), request.limit() - selectedFileCount);
            List<MarketDataFile> pendingFiles = fileClaimService.claim(request, intervals, claimLimit);
            if (pendingFiles.isEmpty()) {
                break;
            }

            selectedFileCount += pendingFiles.size();
            for (MarketDataFile dataFile : pendingFiles) {
                try {
                    BinanceKlineIngestionResult result = ingestionService.ingest(
                        dataFile,
                        request.retryDelay(),
                        request.maxAttempts()
                    );
                    importedFileCount++;
                    parsedRowCount += result.parsedRowCount();
                    affectedRowCount += result.affectedRowCount();
                } catch (RuntimeException e) {
                    failedFileCount++;
                    log.warn(
                        "Failed pending Binance kline file ingestion. marketDataFileId={}, error={}",
                        dataFile.getId(),
                        e.getMessage(),
                        e
                    );
                }
            }
        }

        log.info(
            "Completed Binance pending ingestion. statuses={}, marketTypes={}, symbols={}, quoteAssets={}, intervals={}, periodType={}, startMonth={}, endMonth={}, startDay={}, endDay={}, limit={}, claimSize={}, selectedFileCount={}, importedFileCount={}, failedFileCount={}",
            request.statuses(),
            request.marketTypes(),
            request.symbols(),
            request.quoteAssets(),
            intervals,
            request.periodType(),
            request.startMonth(),
            request.endMonth(),
            request.startDay(),
            request.endDay(),
            request.limit(),
            request.claimSize(),
            selectedFileCount,
            importedFileCount,
            failedFileCount
        );
        return new BinancePendingIngestionResult(
            selectedFileCount,
            importedFileCount,
            failedFileCount,
            parsedRowCount,
            affectedRowCount
        );
    }

    private List<String> resolveIntervals(List<String> intervals) {
        if (
            intervals.size() == 1
                && BinanceJobProperties.TARGET_INTERVALS_TOKEN.equalsIgnoreCase(intervals.get(0))
        ) {
            return BinanceJobProperties.TARGET_INTERVALS;
        }
        for (String interval : intervals) {
            if (!intervalRepository.existsById(interval)) {
                throw new IllegalArgumentException("Unsupported kline interval: " + interval);
            }
        }
        return intervals;
    }
}
