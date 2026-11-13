package wcwdfu.weasel.market.api

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import wcwdfu.weasel.market.api.response.MarketErrorResponse
import wcwdfu.weasel.market.service.MarketApiException

@RestControllerAdvice(assignableTypes = [MarketController::class])
class MarketApiExceptionHandler {
    @ExceptionHandler(MarketApiException::class)
    fun handleMarketApiException(exception: MarketApiException): ResponseEntity<MarketErrorResponse> {
        return ResponseEntity
            .status(exception.status)
            .body<MarketErrorResponse>(
                MarketErrorResponse(
                    exception.code,
                    exception.message,
                    exception.details
                )
            )
    }
}
