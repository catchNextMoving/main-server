package wcwdfu.weasel.admin.batch.service

import org.springframework.http.HttpStatus

class AdminBatchApiException @kotlin.jvm.JvmOverloads constructor(
    val status: HttpStatus,
    val code: String?,
    message: String?,
    details: MutableMap<String, Any?> = java.util.Map.of<String, Any?>()
) : RuntimeException(message) {
    val details: MutableMap<String, Any?>?

    init { this.details = java.util.Map.copyOf<String, Any?>(details) }
}
