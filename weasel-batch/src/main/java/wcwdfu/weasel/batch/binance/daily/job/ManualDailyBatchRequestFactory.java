package wcwdfu.weasel.batch.binance.daily.job;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType;

@Component
@RequiredArgsConstructor
public class ManualDailyBatchRequestFactory {

    private final ManualBatchRequestService requestService;
    private final Environment environment;
    private final Clock clock;

    @Transactional(readOnly = true)
    public DailyMarketDataCoordinatorRequest coordinatorRequest(Long requestId) {
        DailyMarketDataManualRequest request = requestService.require(requestId);
        if (request.getPeriodType() != DailyMarketDataManualRequestPeriodType.DAILY) {
            throw new IllegalArgumentException("Only DAILY requests can run the daily pipeline.");
        }
        return new DailyMarketDataCoordinatorRequest(
            DailyMarketDataPipelineRequest.manual(request, environment, clock),
            1
        );
    }
}
