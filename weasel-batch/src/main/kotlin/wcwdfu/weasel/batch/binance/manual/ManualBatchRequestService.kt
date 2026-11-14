package wcwdfu.weasel.batch.binance.manual

import org.springframework.batch.core.BatchStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository
import java.time.Clock
import java.time.Instant
import java.util.function.Supplier

@Service
class ManualBatchRequestService(
    private val requestRepository: DailyMarketDataManualRequestRepository,
    private val clock: Clock
) {

    @Transactional(readOnly = true)
    fun require(requestId: Long): DailyMarketDataManualRequest {
        val request = requestRepository.findById(requestId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Manual batch request not found: " + requestId) })
        return request
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markWaitingForLock(requestId: Long) { require(requestId).markWaitingForLock() }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markRunning(requestId: Long) { require(requestId).markRunning(Instant.now(clock)) }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun complete(
        requestId: Long,
        status: BatchStatus?,
        completedWithWarnings: Boolean,
        errorMessage: String?
    ) {
        require(requestId).complete(
            status == BatchStatus.COMPLETED,
            completedWithWarnings,
            Instant.now(clock),
            errorMessage
        )
    }
}
