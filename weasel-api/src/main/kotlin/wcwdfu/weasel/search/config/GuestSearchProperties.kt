package wcwdfu.weasel.search.config

import java.util.Arrays

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.*

@Component
class GuestSearchProperties(
    @param:Value("\${app.chart-search.guest.cookie-max-requests:10}") val cookieMaxRequests: Int,
    @param:Value(
        "\${app.chart-search.guest.ip-max-requests:10}"
    ) val ipMaxRequests: Int,
    @param:Value("\${app.chart-search.guest.window-seconds:3600}") val windowSeconds: Long,
    @param:Value(
        "\${app.chart-search.guest.max-concurrent:2}"
    ) val maxConcurrent: Int,
    @param:Value("\${app.chart-search.guest.timeout-seconds:120}") val timeoutSeconds: Long,
    @param:Value(
        "\${app.chart-search.guest.namespace:weasel:guest-search}"
    ) val namespace: String?,
    @Value("\${app.chart-search.guest.trusted-proxies:}") trustedProxies: String?,
    @param:Value(
        "\${server.servlet.session.cookie.secure:true}"
    ) val secureCookie: Boolean,
    @param:Value("\${app.chat.attachment-storage.max-image-bytes:8388608}") val maxImageBytes: Long,
    @param:Value(
        "\${app.chat.attachment-storage.max-pixel-count:16000000}"
    ) val maxPixelCount: Long
) {
    override fun equals(other: Any?): Boolean = this === other || other is GuestSearchProperties && this.cookieMaxRequests == other.cookieMaxRequests && this.ipMaxRequests == other.ipMaxRequests && this.windowSeconds == other.windowSeconds && this.maxConcurrent == other.maxConcurrent && this.timeoutSeconds == other.timeoutSeconds && this.namespace == other.namespace && this.trustedProxies == other.trustedProxies && this.secureCookie == other.secureCookie && this.maxImageBytes == other.maxImageBytes && this.maxPixelCount == other.maxPixelCount

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(cookieMaxRequests)
        result = 31 * result + java.util.Objects.hashCode(ipMaxRequests)
        result = 31 * result + java.util.Objects.hashCode(windowSeconds)
        result = 31 * result + java.util.Objects.hashCode(maxConcurrent)
        result = 31 * result + java.util.Objects.hashCode(timeoutSeconds)
        result = 31 * result + java.util.Objects.hashCode(namespace)
        result = 31 * result + java.util.Objects.hashCode(trustedProxies)
        result = 31 * result + java.util.Objects.hashCode(secureCookie)
        result = 31 * result + java.util.Objects.hashCode(maxImageBytes)
        result = 31 * result + java.util.Objects.hashCode(maxPixelCount)
        return result
    }

    fun timeout(): Duration? { return Duration.ofSeconds(timeoutSeconds) }

    fun leaseMillis(): Long { return (timeoutSeconds + 30) * 1000 }

    fun trustedProxyCidrs(): MutableList<String> {
        return Arrays.stream<String?>(trustedProxies.split(",".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray())
            .map<String> { obj: String -> obj.trim { it <= ' ' } }.filter { s: String -> !s.isEmpty() }.toList()
    }

    final val trustedProxies: String = trustedProxies ?: ""

    init {
        require(!(cookieMaxRequests < 1 || ipMaxRequests < 1 || windowSeconds < 1 || windowSeconds > 86400)) { "Guest search limits must be positive; window must not exceed one day." }
        require(!(maxConcurrent < 1 || timeoutSeconds < 1 || timeoutSeconds > 300)) { "Guest search capacity must be positive; timeout must be at most 300 seconds." }
        require(!(maxImageBytes < 1 || maxImageBytes >= Int.MAX_VALUE || maxPixelCount < 1)) { "Guest image limits must be positive." }
        require(!(namespace == null || !namespace!!.matches("[a-zA-Z0-9:_-]+".toRegex()))) { "Guest search Redis namespace is invalid." }
    }
}
