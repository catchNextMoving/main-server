package wcwdfu.weasel.search.infra;

import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClientResponseException;

public class SearchEngineRequestException extends RuntimeException {

    private final String errorCode;
    private final String userMessage;

    private SearchEngineRequestException(String errorCode, String userMessage, RestClientResponseException cause) {
        super(userMessage, cause);
        this.errorCode = errorCode;
        this.userMessage = userMessage;
    }

    public static SearchEngineRequestException from(RestClientResponseException exception) {
        HttpStatusCode statusCode = exception.getStatusCode();
        if (statusCode.value() == 400 || statusCode.value() == 422) {
            return new SearchEngineRequestException(
                "SEARCH_ENGINE_INVALID_REQUEST",
                "검색 요청 형식이 잘못되었습니다.",
                exception
            );
        }
        if (statusCode.is5xxServerError()) {
            return new SearchEngineRequestException(
                "SEARCH_ENGINE_UNAVAILABLE",
                "검색엔진 서버 처리 중 오류가 발생했습니다.",
                exception
            );
        }
        return new SearchEngineRequestException(
            "SEARCH_ENGINE_REQUEST_FAILED",
            "검색엔진 요청이 실패했습니다.",
            exception
        );
    }

    public String errorCode() {
        return errorCode;
    }

    public String userMessage() {
        return userMessage;
    }
}
