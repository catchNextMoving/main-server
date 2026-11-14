package wcwdfu.weasel.search.infra

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.min
import kotlin.math.max
import java.util.Optional

import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException
import java.util.*
import java.util.concurrent.TimeoutException

class SearchEngineRequestException private constructor(
    private val errorCode: ChartSearchErrorCode,
    diagnosticMessage: String?,
    private val machineCode: String?,
    private val retryAfterSeconds: Long,
    private val retryable: Boolean,
    cause: RuntimeException?
) : RuntimeException(diagnosticMessage, cause) {
    fun errorCode(): String? { return errorCode.name }

    fun publicErrorCode(): ChartSearchErrorCode { return errorCode }

    fun machineCode(): String? { return machineCode }

    fun retryAfterSeconds(): Long { return retryAfterSeconds }

    fun retryable(): Boolean { return retryable }

    companion object {
        fun from(
            exception: RestClientResponseException,
            objectMapper: ObjectMapper
        ): SearchEngineRequestException {
            val statusCode = exception.getStatusCode()
            val error: SearchEngineErrorResponse.Error? = error(exception, objectMapper)
            val machineCode = if (error == null) null else error.code
            val retryAfterSeconds: Long = retryAfterSeconds(exception)
            if (machineCode != null) {
                return SearchEngineRequestException(
                    publicErrorCode(machineCode)!!,
                    Companion.diagnosticMessage(error!!),
                    machineCode,
                    retryAfterSeconds,
                    isRetryable(machineCode),
                    exception
                )
            }
            if (statusCode.value() == 400 || statusCode.value() == 422) {
                return SearchEngineRequestException(
                    ChartSearchErrorCode.INVALID_REQUEST,
                    "Search engine rejected the request.",
                    null,
                    retryAfterSeconds,
                    false,
                    exception
                )
            }
            if (statusCode.is5xxServerError()) {
                return SearchEngineRequestException(
                    ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
                    "Search engine returned a server error.",
                    null,
                    retryAfterSeconds,
                    false,
                    exception
                )
            }
            return SearchEngineRequestException(
                ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
                "Search engine request failed.",
                null,
                retryAfterSeconds,
                false,
                exception
            )
        }

        fun unavailable(cause: RuntimeException?): SearchEngineRequestException {
            return SearchEngineRequestException(
                ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
                "Search engine is unavailable.",
                null,
                -1,
                false,
                cause
            )
        }

        fun fromTransport(cause: RestClientException?): Optional<SearchEngineRequestException> {
            if (isConnectFailure(cause)) return Optional.of<SearchEngineRequestException>(unavailable(cause))
            if (hasTimeoutCause(cause)) return Optional.of<SearchEngineRequestException>(timeout(cause))
            if (cause is ResourceAccessException) return Optional.of<SearchEngineRequestException>(unavailable(cause))
            return Optional.empty<SearchEngineRequestException>()
        }

        fun timeout(cause: RuntimeException?): SearchEngineRequestException {
            return SearchEngineRequestException(
                ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
                "Search engine request timed out.",
                null,
                -1,
                false,
                cause
            )
        }

        private fun error(
            exception: RestClientResponseException,
            objectMapper: ObjectMapper
        ): SearchEngineErrorResponse.Error? {
            try {
                val response: SearchEngineErrorResponse? = objectMapper.readValue<SearchEngineErrorResponse?>(
                    exception.getResponseBodyAsString(),
                    SearchEngineErrorResponse::class.java
                )
                val error = if (response == null) null else response.error
                if (error == null || error.code == null || !error.code.matches("[A-Z0-9_]{1,60}".toRegex())) {
                    return null
                }
                return error
            } catch (exceptionIgnored: JacksonException) {
                return null
            }
        }

        private fun retryAfterSeconds(exception: RestClientResponseException): Long {
            if (exception.getResponseHeaders() == null) return -1
            val value = exception.getResponseHeaders()!!.getFirst("Retry-After")
            if (value == null || value.isJavaBlank()) return -1
            try {
                return min(max(value.trim { it <= ' ' }.toLong(), 0), 30)
            } catch (exceptionIgnored: NumberFormatException) {
                return -1
            }
        }

        private fun publicErrorCode(machineCode: String): ChartSearchErrorCode? {
            return SearchEngineFailureCodeMapper.fromMachineCode(machineCode)
        }

        private fun diagnosticMessage(error: SearchEngineErrorResponse.Error): String? {
            if (error.message == null || error.message.isJavaBlank()) {
                return "Search engine returned error code: " + error.code
            }
            return "Search engine returned %s: %s".format(error.code, error.message)
        }

        private fun hasTimeoutCause(throwable: Throwable?): Boolean {
            var current = throwable
            while (current != null) {
                if (current is SocketTimeoutException
                    || current is HttpTimeoutException
                    || current is TimeoutException
                ) { return true }
                current = current.cause
            }
            return false
        }

        private fun isConnectFailure(throwable: Throwable?): Boolean {
            var current = throwable
            while (current != null) {
                if (current is ConnectException
                    || current is HttpConnectTimeoutException
                    || current is NoRouteToHostException
                    || current is UnknownHostException
                ) { return true }
                if (current is SocketTimeoutException && isConnectTimeout(current)) return true
                current = current.cause
            }
            return false
        }

        private fun isConnectTimeout(throwable: Throwable): Boolean {
            val message = throwable.message
            if (message != null && message.lowercase().contains("connect")) return true
            for (element in throwable.getStackTrace()) {
                if (element.getMethodName().lowercase().contains("connect")) return true
            }
            return false
        }

        private fun isRetryable(machineCode: String?): Boolean {
            return "REQUEST_IN_PROGRESS" == machineCode
                    || "IDEMPOTENCY_STORE_UNAVAILABLE" == machineCode
        }
    }
}
