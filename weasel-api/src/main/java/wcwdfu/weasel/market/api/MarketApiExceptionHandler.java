package wcwdfu.weasel.market.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import wcwdfu.weasel.market.api.response.MarketErrorResponse;
import wcwdfu.weasel.market.service.MarketApiException;

@RestControllerAdvice(assignableTypes = MarketController.class)
public class MarketApiExceptionHandler {

    @ExceptionHandler(MarketApiException.class)
    public ResponseEntity<MarketErrorResponse> handleMarketApiException(MarketApiException exception) {
        return ResponseEntity
            .status(exception.getStatus())
            .body(new MarketErrorResponse(
                exception.getCode(),
                exception.getMessage(),
                exception.getDetails()
            ));
    }
}
