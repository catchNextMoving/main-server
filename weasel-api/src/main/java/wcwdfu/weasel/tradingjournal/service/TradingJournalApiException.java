package wcwdfu.weasel.tradingjournal.service;

import java.util.Map;
import org.springframework.http.HttpStatus;

public class TradingJournalApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> details;

    public TradingJournalApiException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of(), null);
    }

    public TradingJournalApiException(
        HttpStatus status,
        String code,
        String message,
        Map<String, Object> details,
        Throwable cause
    ) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
