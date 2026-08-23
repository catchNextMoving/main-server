package wcwdfu.weasel.search.infra;

import java.util.Locale;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

public class SearchEngineRequestException extends RuntimeException {

    private final String errorCode;
    private final String userMessage;
    private final String machineCode;
    private final long retryAfterSeconds;
    private final boolean retryable;

    private SearchEngineRequestException(
        String errorCode,
        String userMessage,
        String machineCode,
        long retryAfterSeconds,
        boolean retryable,
        RuntimeException cause
    ) {
        super(userMessage, cause);
        this.errorCode = errorCode;
        this.userMessage = userMessage;
        this.machineCode = machineCode;
        this.retryAfterSeconds = retryAfterSeconds;
        this.retryable = retryable;
    }

    public static SearchEngineRequestException from(
        RestClientResponseException exception,
        ObjectMapper objectMapper
    ) {
        HttpStatusCode statusCode = exception.getStatusCode();
        String machineCode = machineCode(exception, objectMapper);
        long retryAfterSeconds = retryAfterSeconds(exception);
        if (machineCode != null) {
            return new SearchEngineRequestException(
                internalErrorCode(machineCode),
                userMessage(machineCode),
                machineCode,
                retryAfterSeconds,
                isRetryable(machineCode),
                exception
            );
        }
        if (statusCode.value() == 400 || statusCode.value() == 422) {
            return new SearchEngineRequestException(
                "SEARCH_ENGINE_INVALID_REQUEST",
                "검색 요청 형식이 잘못되었습니다.",
                null,
                retryAfterSeconds,
                false,
                exception
            );
        }
        if (statusCode.is5xxServerError()) {
            return new SearchEngineRequestException(
                "SEARCH_ENGINE_UNAVAILABLE",
                "검색엔진 서버 처리 중 오류가 발생했습니다.",
                null,
                retryAfterSeconds,
                false,
                exception
            );
        }
        return new SearchEngineRequestException(
            "SEARCH_ENGINE_REQUEST_FAILED",
            "검색엔진 요청이 실패했습니다.",
            null,
            retryAfterSeconds,
            false,
            exception
        );
    }

    public static SearchEngineRequestException unavailable(RuntimeException cause) {
        return new SearchEngineRequestException(
            "SEARCH_ENGINE_UNAVAILABLE",
            "검색엔진 서버에 연결할 수 없습니다.",
            null,
            -1,
            false,
            cause
        );
    }

    private static String machineCode(
        RestClientResponseException exception,
        ObjectMapper objectMapper
    ) {
        try {
            SearchEngineErrorResponse response = objectMapper.readValue(
                exception.getResponseBodyAsString(),
                SearchEngineErrorResponse.class
            );
            String code = response == null || response.error() == null
                ? null
                : response.error().code();
            if (code == null || !code.matches("[A-Z0-9_]{1,60}")) return null;
            return code;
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

    private static String internalErrorCode(String machineCode) {
        return "SEARCH_ENGINE_" + machineCode.toUpperCase(Locale.ROOT);
    }

    private static String userMessage(String machineCode) {
        return switch (machineCode) {
            case "REQUEST_IN_PROGRESS" -> "동일한 검색 단계가 아직 처리 중입니다.";
            case "IDEMPOTENCY_STORE_UNAVAILABLE" -> "검색 중복 방지 저장소를 사용할 수 없습니다.";
            case "FEATURE_VERSION_MISMATCH",
                 "CONTEXT_SCHEMA_VERSION_MISMATCH",
                 "SEARCH_OPTIONS_MISMATCH" -> "검색엔진 연동 버전 또는 옵션이 일치하지 않습니다.";
            case "IDEMPOTENCY_KEY_REQUIRED",
                 "INVALID_IDEMPOTENCY_KEY",
                 "IDEMPOTENCY_KEY_REUSED" -> "검색 중복 방지 요청 정보가 올바르지 않습니다.";
            default -> "검색엔진 요청이 실패했습니다.";
        };
    }

    private static boolean isRetryable(String machineCode) {
        return "REQUEST_IN_PROGRESS".equals(machineCode)
            || "IDEMPOTENCY_STORE_UNAVAILABLE".equals(machineCode);
    }

    public String errorCode() {
        return errorCode;
    }

    public String userMessage() {
        return userMessage;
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
