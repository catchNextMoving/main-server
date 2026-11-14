package wcwdfu.weasel.community.service

import org.springframework.http.HttpStatus
import wcwdfu.weasel.community.api.response.CommunityFieldError

class CommunityApiException : RuntimeException {
    val status: HttpStatus
    val code: String?
    val fieldErrors: MutableList<CommunityFieldError>?

    constructor(status: HttpStatus, code: String?, message: String?, cause: Throwable?) : super(message, cause) {
        this.status = status
        this.code = code
        this.fieldErrors = mutableListOf<CommunityFieldError>()
    }

    @kotlin.jvm.JvmOverloads
    constructor(
        status: HttpStatus,
        code: String?,
        message: String?,
        fieldErrors: MutableList<CommunityFieldError>? = mutableListOf<CommunityFieldError>()
    ) : super(message) {
        this.status = status
        this.code = code
        this.fieldErrors =
            if (fieldErrors == null) mutableListOf<CommunityFieldError>() else java.util.List.copyOf<CommunityFieldError>(
                fieldErrors
            )
    }
}
