package wcwdfu.weasel.market.service

import org.springframework.http.HttpStatus

class MarketApiException(
    val status: HttpStatus,
    val code: String?,
    message: String?,
    val details: MutableMap<String, Any?>?
) : RuntimeException(message)
