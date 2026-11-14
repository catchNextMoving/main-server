package wcwdfu.weasel.user.identity.api

import java.time.Instant

@kotlin.jvm.JvmRecord
data class IdentityVerificationErrorResponse(
    val code: String?,
    val message: String?,
    val details: MutableMap<String, Any?>?,
    val timestamp: Instant?
) {
    companion object {
        fun of(code: String?, message: String?): IdentityVerificationErrorResponse {
            return IdentityVerificationErrorResponse(code, message, java.util.Map.of<String, Any?>(), Instant.now())
        }

        fun of(
            code: String?,
            message: String?,
            details: MutableMap<String, Any?>?
        ): IdentityVerificationErrorResponse {
            return IdentityVerificationErrorResponse(
                code,
                message,
                if (details == null) java.util.Map.of<String, Any?>() else details,
                Instant.now()
            )
        }
    }
}
