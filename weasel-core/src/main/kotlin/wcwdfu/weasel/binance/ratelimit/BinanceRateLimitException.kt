package wcwdfu.weasel.binance.ratelimit

import java.time.Instant

/** Admission refused before sending, or an explicit HTTP 429/418 response.  */
class BinanceRateLimitException @kotlin.jvm.JvmOverloads constructor(
    val code: String?,
    val retryAt: Instant?,
    val isDefinitelyNotExecuted: Boolean = true
) : RuntimeException(
    code
)
