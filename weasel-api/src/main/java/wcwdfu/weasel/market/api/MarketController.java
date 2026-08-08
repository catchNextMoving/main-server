package wcwdfu.weasel.market.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.market.api.response.MarketCandleResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogResponse;
import wcwdfu.weasel.market.service.MarketDataQueryService;

@RestController
@RequestMapping("/api/v1/market")
public class MarketController {

    private final MarketDataQueryService marketDataQueryService;

    public MarketController(MarketDataQueryService marketDataQueryService) {
        this.marketDataQueryService = marketDataQueryService;
    }

    @GetMapping("/catalog")
    public MarketCatalogResponse catalog() {
        return marketDataQueryService.catalog();
    }

    @GetMapping("/candles")
    public MarketCandleResponse candles(
        @RequestParam(required = false) String listingId,
        @RequestParam(required = false) String timeframe,
        @RequestParam(required = false) Long startTime,
        @RequestParam(required = false) Long endTime
    ) {
        return marketDataQueryService.candles(listingId, timeframe, startTime, endTime);
    }

    @GetMapping("/candles/latest")
    public MarketCandleResponse latestCandles(
        @RequestParam(required = false) String listingId,
        @RequestParam(required = false) String timeframe,
        @RequestParam(required = false) Integer limit,
        @RequestParam(required = false) Long endTime
    ) {
        return marketDataQueryService.latestCandles(listingId, timeframe, limit, endTime);
    }
}
