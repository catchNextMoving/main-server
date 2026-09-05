package wcwdfu.weasel.batch.binance.job;

import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;

@Service
@RequiredArgsConstructor
public class ManualDailyBatchRequestService {

    private final DailyMarketDataManualRequestRepository requestRepository;
    private final Environment environment;
    private final Clock clock;

    @Transactional(readOnly = true)
    public DailyMarketDataManualRequest require(Long requestId) {
        DailyMarketDataManualRequest request = requestRepository.findById(requestId)
            .orElseThrow(() -> new IllegalArgumentException("Manual batch request not found: " + requestId));
        return request;
    }

    @Transactional(readOnly = true)
    public DailyMarketDataCoordinatorRequest coordinatorRequest(Long requestId) {
        DailyMarketDataManualRequest request = require(requestId);
        if (request.getPeriodType() != DailyMarketDataManualRequestPeriodType.DAILY) {
            throw new IllegalArgumentException("Only DAILY requests can run the daily pipeline.");
        }
        return new DailyMarketDataCoordinatorRequest(
            DailyMarketDataPipelineRequest.manual(request, environment, clock),
            1
        );
    }

    @Transactional(readOnly = true)
    public HistoricalMonthRecoveryRequest monthlyRequest(Long requestId) {
        return HistoricalMonthRecoveryRequest.manual(require(requestId), environment, clock);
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
