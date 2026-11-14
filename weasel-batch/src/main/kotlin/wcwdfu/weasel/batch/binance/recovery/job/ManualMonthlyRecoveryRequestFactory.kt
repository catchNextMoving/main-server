package wcwdfu.weasel.batch.binance.recovery.job

import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import java.time.Clock

@Component
class ManualMonthlyRecoveryRequestFactory(
    private val requestService: ManualBatchRequestService,
    private val environment: Environment,
    private val clock: Clock
) {

    @Transactional(readOnly = true)
    fun monthlyRequest(requestId: Long?): HistoricalMonthRecoveryRequest {
        return HistoricalMonthRecoveryRequest.manual(requestService.require(requestId!!), environment, clock)
    }
}
