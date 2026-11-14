package wcwdfu.weasel.search.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

@Component
class ChartSearchExecutionProperties(
    @Value("\${app.chart-search.execution-lease-seconds:120}") executionLeaseSeconds: Long,
    @Value("\${app.chart-search.recovery-batch-size:100}") recoveryBatchSize: Int
) {
    private val executionLease: Duration
    private val recoveryBatchSize: Int

    init {
        require(executionLeaseSeconds >= 1) { "Chart search execution lease must be positive." }
        require(recoveryBatchSize >= 1) { "Chart search recovery batch size must be positive." }
        this.executionLease = Duration.ofSeconds(executionLeaseSeconds)
        this.recoveryBatchSize = recoveryBatchSize
    }

    fun leaseExpiresAt(now: Instant): Instant? { return now.plus(executionLease) }

    fun recoveryBatchSize(): Int { return recoveryBatchSize }
}
