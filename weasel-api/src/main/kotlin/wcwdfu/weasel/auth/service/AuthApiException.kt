package wcwdfu.weasel.auth.service

import org.springframework.http.HttpStatus

class AuthApiException(
    val status: HttpStatus,
    val code: String?,
    message: String?,
    val details: MutableMap<String, Any?>?
) : RuntimeException(message)
