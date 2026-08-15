package wcwdfu.weasel.batch.binance.ingestion;

import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinancePendingIngestionRequest;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
public class BinancePendingFileClaimService {

    private final MarketDataFileRepository dataFileRepository;

    public BinancePendingFileClaimService(MarketDataFileRepository dataFileRepository) {
        this.dataFileRepository = dataFileRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<MarketDataFile> claim(BinancePendingIngestionRequest request, List<String> intervals, int claimLimit) {
        Instant claimTime = Instant.now();
        boolean periodRangeEmpty = !request.periodFilter().hasRange();
        while (true) {
            List<Long> claimedIds = claimQueueIds(request, intervals, claimLimit, periodRangeEmpty, claimTime);
            if (claimedIds.isEmpty()) {
                return List.of();
            }

            List<MarketDataFile> selectedFiles = dataFileRepository.findClaimedQueueByIdIn(claimedIds);
            List<MarketDataFile> claimedFiles = selectedFiles.stream()
                .filter(file -> recoverOrClaim(file, request, claimTime))
                .toList();
            dataFileRepository.saveAllAndFlush(selectedFiles);
            if (!claimedFiles.isEmpty()) {
                return claimedFiles;
            }
        }
    }

    private List<Long> claimQueueIds(
        BinancePendingIngestionRequest request,
        List<String> intervals,
        int claimLimit,
        boolean periodRangeEmpty,
        Instant claimTime
    ) {
        return dataFileRepository.claimQueueIds(
            request.statuses().stream().map(MarketDataFileStatus::name).toList(),
            collectionOrAllMarketTypeNames(request.marketTypes()),
            request.marketTypes().isEmpty(),
            collectionOrSentinel(request.symbols()),
            request.symbols().isEmpty(),
            collectionOrSentinel(request.quoteAssets()),
            request.quoteAssets().isEmpty(),
            collectionOrSentinel(intervals),
            intervals.isEmpty(),
            periodTypeOrSentinel(request),
            request.periodType() == null,
            request.periodFilter().periodStartInclusive(),
            request.periodFilter().periodEndExclusive(),
            periodRangeEmpty,
            claimTime,
            request.maxAttempts(),
            claimLimit
        );
    }

    boolean recoverOrClaim(
        MarketDataFile dataFile,
        BinancePendingIngestionRequest request,
        Instant claimTime
    ) {
        if (dataFile.getStatus() == MarketDataFileStatus.IMPORTING
            && dataFile.getAttemptCount() >= request.maxAttempts()) {
            dataFile.markFailed("Ingestion lease expired after maximum attempts.");
            return false;
        }
        dataFile.markClaimed(claimTime, claimTime.plus(request.leaseDuration()));
        return true;
    }

    private List<String> collectionOrAllMarketTypeNames(List<MarketType> marketTypes) {
        if (marketTypes.isEmpty()) {
            return List.of(MarketType.values()).stream()
                .map(MarketType::name)
                .toList();
        }
        return marketTypes.stream()
            .map(MarketType::name)
            .toList();
    }

    private List<String> collectionOrSentinel(List<String> values) {
        if (values.isEmpty()) {
            return List.of("__NO_FILTER__");
        }
        return values;
    }

    private String periodTypeOrSentinel(BinancePendingIngestionRequest request) {
        if (request.periodType() == null) {
            return "__NO_FILTER__";
        }
        return request.periodType().name();
    }
}
