package wcwdfu.weasel.search.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class ChartSearchStreamConnectionProperties(
    @Value("\${app.chart-search.stream.max-connections-per-user:4}") maxConnections: Int,
    @Value("\${app.chart-search.stream.connection-lease-millis:60000}") leaseMillis: Long,
    @Value("\${app.chart-search.stream.connection-namespace:weasel:chart-search:connections}") namespace: String,
    @Value("\${app.chart-search.stream.heartbeat-interval-millis:15000}") heartbeatMillis: Long
) {
    private val maxConnections: Int
    private val leaseMillis: Long
    private val namespace: String

    init {
        require(maxConnections >= 1) { "SSE connection limit must be positive." }
        require(!(heartbeatMillis <= 0 || heartbeatMillis >= leaseMillis)) { "SSE heartbeat interval must be positive and shorter than the lease." }
        require(!(namespace == null || namespace.isJavaBlank())) { "SSE connection namespace must not be blank." }
        this.maxConnections = maxConnections
        this.leaseMillis = leaseMillis
        this.namespace = namespace
    }

    fun maxConnections(): Int { return maxConnections }

    fun leaseMillis(): Long { return leaseMillis }

    fun namespace(): String { return namespace }
}
