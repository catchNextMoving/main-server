package wcwdfu.weasel.tradingjournal.service

import org.springframework.http.HttpStatus

class TradingJournalApiException @kotlin.jvm.JvmOverloads constructor(
    val status: HttpStatus,
    val code: String?,
    message: String?,
    val details: MutableMap<String, Any?>? = java.util.Map.of<String, Any?>(),
    cause: Throwable? = null
) : RuntimeException(message, cause)
