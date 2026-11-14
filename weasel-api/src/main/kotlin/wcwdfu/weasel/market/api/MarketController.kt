package wcwdfu.weasel.market.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.market.api.response.MarketCandleResponse
import wcwdfu.weasel.market.api.response.MarketCatalogResponse
import wcwdfu.weasel.market.service.MarketDataQueryService

@RestController
@RequestMapping("/api/v1/market")
class MarketController(private val marketDataQueryService: MarketDataQueryService) {
    @GetMapping("/catalog")
    fun catalog(): MarketCatalogResponse? { return marketDataQueryService.catalog() }

    @GetMapping("/candles")
    fun candles(
        @RequestParam(required = false) listingId: String?,
        @RequestParam(required = false) timeframe: String?,
        @RequestParam(required = false) startTime: Long?,
        @RequestParam(required = false) endTime: Long?
    ): MarketCandleResponse? { return marketDataQueryService.candles(listingId, timeframe, startTime, endTime) }

    @GetMapping("/candles/latest")
    fun latestCandles(
        @RequestParam(required = false) listingId: String?,
        @RequestParam(required = false) timeframe: String?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) endTime: Long?
    ): MarketCandleResponse? { return marketDataQueryService.latestCandles(listingId, timeframe, limit, endTime) }
}
