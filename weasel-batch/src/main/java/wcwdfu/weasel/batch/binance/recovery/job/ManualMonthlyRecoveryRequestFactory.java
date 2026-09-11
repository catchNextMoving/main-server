package wcwdfu.weasel.batch.binance.recovery.job;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;

@Component
@RequiredArgsConstructor
public class ManualMonthlyRecoveryRequestFactory {

    private final ManualBatchRequestService requestService;
    private final Environment environment;
    private final Clock clock;

    @Transactional(readOnly = true)
    public HistoricalMonthRecoveryRequest monthlyRequest(Long requestId) {
        return HistoricalMonthRecoveryRequest.manual(requestService.require(requestId), environment, clock);
    }
}
