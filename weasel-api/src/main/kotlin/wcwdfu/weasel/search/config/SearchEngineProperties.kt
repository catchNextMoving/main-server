package wcwdfu.weasel.search.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class SearchEngineProperties(
    @Value("\${app.search-engine.base-url}") baseUrl: String?,
    @Value("\${app.search-engine.connect-timeout-seconds:5}") connectTimeoutSeconds: Long,
    @Value("\${app.search-engine.timeout-seconds}") timeoutSeconds: Long
) {
    private val baseUrl: String?
    private val connectTimeout: Duration
    private val readTimeout: Duration

    init {
        this.baseUrl = if (baseUrl == null) null else baseUrl.trim { it <= ' ' }
        this.connectTimeout = Duration.ofSeconds(connectTimeoutSeconds)
        this.readTimeout = Duration.ofSeconds(timeoutSeconds)
        validateReady()
    }

    fun baseUrl(): String? { return baseUrl }

    fun connectTimeout(): Duration { return connectTimeout }

    fun readTimeout(): Duration { return readTimeout }

    private fun validateReady() {
        check(!(baseUrl == null || baseUrl.isJavaBlank())) { "Search engine base URL is not configured." }
        check(!(connectTimeout.isZero() || connectTimeout.isNegative())) { "Search engine connect timeout must be positive." }
        check(!(readTimeout.isZero() || readTimeout.isNegative())) { "Search engine read timeout must be positive." }
    }
}
