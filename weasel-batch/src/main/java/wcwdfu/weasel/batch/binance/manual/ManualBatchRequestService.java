package wcwdfu.weasel.batch.binance.manual;

import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;

@Service
@RequiredArgsConstructor
public class ManualBatchRequestService {

    private final DailyMarketDataManualRequestRepository requestRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public DailyMarketDataManualRequest require(Long requestId) {
        DailyMarketDataManualRequest request = requestRepository.findById(requestId)
            .orElseThrow(() -> new IllegalArgumentException("Manual batch request not found: " + requestId));
        return request;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markWaitingForLock(Long requestId) {
        require(requestId).markWaitingForLock();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRunning(Long requestId) {
        require(requestId).markRunning(Instant.now(clock));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void complete(
        Long requestId,
        BatchStatus status,
        boolean completedWithWarnings,
        String errorMessage
    ) {
        require(requestId).complete(
            status == BatchStatus.COMPLETED,
            completedWithWarnings,
            Instant.now(clock),
            errorMessage
        );
    }
}
