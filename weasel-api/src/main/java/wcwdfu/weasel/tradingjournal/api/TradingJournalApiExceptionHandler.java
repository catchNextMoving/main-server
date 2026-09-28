package wcwdfu.weasel.tradingjournal.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException;

@RestControllerAdvice(assignableTypes = {
    TradingJournalController.class,
    AdminTradingJournalEntitlementController.class
})
public class TradingJournalApiExceptionHandler {

    @ExceptionHandler(BinanceRateLimitException.class)
    ResponseEntity<TradingJournalResponses.Error> handleRateLimit(BinanceRateLimitException exception) {
        return ResponseEntity.status(503).body(new TradingJournalResponses.Error(
            exception.getCode(), "Binance requests are temporarily delayed. Retry after retryAt.",
            java.util.Map.of("retryAt", exception.getRetryAt().toString())
        ));
    }

    @ExceptionHandler(TradingJournalApiException.class)
    ResponseEntity<TradingJournalResponses.Error> handle(TradingJournalApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(new TradingJournalResponses.Error(
            exception.getCode(), exception.getMessage(), exception.getDetails()
        ));
    }
}
