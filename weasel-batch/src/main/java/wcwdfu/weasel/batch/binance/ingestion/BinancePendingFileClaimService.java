package wcwdfu.weasel.batch.binance.ingestion;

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
        boolean periodRangeEmpty = !request.periodFilter().hasRange();
        List<Long> claimedIds = dataFileRepository.claimQueueIds(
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
            claimLimit
        );
        if (claimedIds.isEmpty()) {
            return List.of();
        }

        List<MarketDataFile> claimedFiles = dataFileRepository.findClaimedQueueByIdIn(claimedIds);
        for (MarketDataFile claimedFile : claimedFiles) {
            claimedFile.markImporting();
        }
        return dataFileRepository.saveAllAndFlush(claimedFiles);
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
