package wcwdfu.weasel.tradingjournal.api

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException

@RestControllerAdvice(
    assignableTypes = [TradingJournalController::class, AdminTradingJournalEntitlementController::class
    ]
)
class TradingJournalApiExceptionHandler {
    @ExceptionHandler(BinanceRateLimitException::class)
    fun handleRateLimit(exception: BinanceRateLimitException): ResponseEntity<TradingJournalResponses.Error> {
        return ResponseEntity.status(503).body<TradingJournalResponses.Error>(
            TradingJournalResponses.Error(
                exception.code, "Binance requests are temporarily delayed. Retry after retryAt.",
                java.util.Map.of<String, Any?>("retryAt", exception.retryAt.toString())
            )
        )
    }

    @ExceptionHandler(TradingJournalApiException::class)
    fun handle(exception: TradingJournalApiException): ResponseEntity<TradingJournalResponses.Error> {
        return ResponseEntity.status(exception.status).body<TradingJournalResponses.Error>(
            TradingJournalResponses.Error(
                exception.code, exception.message, exception.details
            )
        )
    }
}
