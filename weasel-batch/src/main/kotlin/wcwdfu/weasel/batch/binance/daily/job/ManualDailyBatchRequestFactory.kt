package wcwdfu.weasel.batch.binance.daily.job

import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType
import java.time.Clock

@Component
class ManualDailyBatchRequestFactory(
    private val requestService: ManualBatchRequestService,
    private val environment: Environment,
    private val clock: Clock
) {

    @Transactional(readOnly = true)
    fun coordinatorRequest(requestId: Long?): DailyMarketDataCoordinatorRequest {
        val request = requestService.require(requestId!!)
        require(request.periodType == DailyMarketDataManualRequestPeriodType.DAILY) { "Only DAILY requests can run the daily pipeline." }
        return DailyMarketDataCoordinatorRequest(
            DailyMarketDataPipelineRequest.manual(request, environment, clock),
            1
        )
    }
}
