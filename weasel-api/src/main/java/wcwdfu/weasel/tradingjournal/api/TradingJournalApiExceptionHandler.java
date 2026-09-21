package wcwdfu.weasel.tradingjournal.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;

@RestControllerAdvice(assignableTypes = {
    TradingJournalController.class,
    AdminTradingJournalEntitlementController.class
})
public class TradingJournalApiExceptionHandler {

    @ExceptionHandler(TradingJournalApiException.class)
    ResponseEntity<TradingJournalResponses.Error> handle(TradingJournalApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(new TradingJournalResponses.Error(
            exception.getCode(), exception.getMessage(), exception.getDetails()
        ));
    }
}
