package wcwdfu.weasel.chat.service

import org.springframework.http.HttpStatus

class ChatApiException(
    val status: HttpStatus,
    val code: String?,
    message: String?,
    val details: MutableMap<String, Any?>?
) : RuntimeException(message)
