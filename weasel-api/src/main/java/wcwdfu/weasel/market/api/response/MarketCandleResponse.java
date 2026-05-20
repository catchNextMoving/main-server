package wcwdfu.weasel.market.api.response;

import java.util.List;

public record MarketCandleResponse(
    String listingId,
    String assetClass,
    String exchange,
    String instrumentType,
    String market,
    String symbol,
    String dataProvider,
    String timeframe,
    List<MarketCandleDataResponse> candles
) {
}
