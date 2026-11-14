package wcwdfu.weasel.search.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class ChartSearchRateLimitProperties(
    @Value("\${app.chart-search.rate-limit.user-max-requests:20}") maxRequests: Int,
    @Value("\${app.chart-search.rate-limit.window-seconds:3600}") windowSeconds: Long
) {
    private val maxRequests: Int
    private val window: Duration?

    init {
        require(maxRequests >= 1) { "Chart search rate limit must be positive." }
        require(windowSeconds >= 1) { "Chart search rate limit window must be positive." }
        this.maxRequests = maxRequests
        this.window = Duration.ofSeconds(windowSeconds)
    }

    fun maxRequests(): Int { return maxRequests }

    fun window(): Duration? { return window }
}
