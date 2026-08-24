package wcwdfu.weasel.search.infra;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;

public class SearchEngineRequestException extends RuntimeException {

    private final ChartSearchErrorCode errorCode;
    private final String machineCode;
    private final long retryAfterSeconds;
    private final boolean retryable;

    private SearchEngineRequestException(
        ChartSearchErrorCode errorCode,
        String diagnosticMessage,
        String machineCode,
        long retryAfterSeconds,
        boolean retryable,
        RuntimeException cause
    ) {
        super(diagnosticMessage, cause);
        this.errorCode = errorCode;
        this.machineCode = machineCode;
        this.retryAfterSeconds = retryAfterSeconds;
        this.retryable = retryable;
    }

    public static SearchEngineRequestException from(
        RestClientResponseException exception,
        ObjectMapper objectMapper
    ) {
        HttpStatusCode statusCode = exception.getStatusCode();
        SearchEngineErrorResponse.Error error = error(exception, objectMapper);
        String machineCode = error == null ? null : error.code();
        long retryAfterSeconds = retryAfterSeconds(exception);
        if (machineCode != null) {
            return new SearchEngineRequestException(
                publicErrorCode(machineCode),
                diagnosticMessage(error),
                machineCode,
                retryAfterSeconds,
                isRetryable(machineCode),
                exception
            );
        }
        if (statusCode.value() == 400 || statusCode.value() == 422) {
            return new SearchEngineRequestException(
                ChartSearchErrorCode.INVALID_REQUEST,
                "Search engine rejected the request.",
                null,
                retryAfterSeconds,
                false,
                exception
            );
        }
        if (statusCode.is5xxServerError()) {
            return new SearchEngineRequestException(
                ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
                "Search engine returned a server error.",
                null,
                retryAfterSeconds,
                false,
                exception
            );
        }
        return new SearchEngineRequestException(
            ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
            "Search engine request failed.",
            null,
            retryAfterSeconds,
            false,
            exception
        );
    }

    public static SearchEngineRequestException unavailable(RuntimeException cause) {
        return new SearchEngineRequestException(
            ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
            "Search engine is unavailable.",
            null,
            -1,
            false,
            cause
        );
    }

    public static SearchEngineRequestException resourceAccess(RuntimeException cause) {
        return hasTimeoutCause(cause) ? timeout(cause) : unavailable(cause);
    }

    public static SearchEngineRequestException timeout(RuntimeException cause) {
        return new SearchEngineRequestException(
            ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
            "Search engine request timed out.",
            null,
            -1,
            false,
            cause
        );
    }

    private static SearchEngineErrorResponse.Error error(
        RestClientResponseException exception,
        ObjectMapper objectMapper
    ) {
        try {
            SearchEngineErrorResponse response = objectMapper.readValue(
                exception.getResponseBodyAsString(),
                SearchEngineErrorResponse.class
            );
            SearchEngineErrorResponse.Error error = response == null ? null : response.error();
            if (error == null || error.code() == null || !error.code().matches("[A-Z0-9_]{1,60}")) {
                return null;
            }
            return error;
        } catch (JacksonException exceptionIgnored) {
            return null;
        }
    }

    private static long retryAfterSeconds(RestClientResponseException exception) {
        if (exception.getResponseHeaders() == null) return -1;
        String value = exception.getResponseHeaders().getFirst("Retry-After");
        if (value == null || value.isBlank()) return -1;
        try {
            return Math.min(Math.max(Long.parseLong(value.trim()), 0), 30);
        } catch (NumberFormatException exceptionIgnored) {
            return -1;
        }
    }

    private static ChartSearchErrorCode publicErrorCode(String machineCode) {
        return switch (machineCode) {
            case "REQUEST_IN_PROGRESS" -> ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT;
            case "IDEMPOTENCY_STORE_UNAVAILABLE" -> ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE;
            default -> ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR;
        };
    }

    private static String diagnosticMessage(SearchEngineErrorResponse.Error error) {
        if (error.message() == null || error.message().isBlank()) {
            return "Search engine returned error code: " + error.code();
        }
        return "Search engine returned %s: %s".formatted(error.code(), error.message());
    }

    private static boolean hasTimeoutCause(Throwable throwable) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof SocketTimeoutException
                || current instanceof HttpTimeoutException
                || current instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRetryable(String machineCode) {
        return "REQUEST_IN_PROGRESS".equals(machineCode)
            || "IDEMPOTENCY_STORE_UNAVAILABLE".equals(machineCode);
    }

    public String errorCode() {
        return errorCode.name();
    }

    public ChartSearchErrorCode publicErrorCode() {
        return errorCode;
    }

    public String machineCode() {
        return machineCode;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public boolean retryable() {
        return retryable;
    }
}
