package wcwdfu.weasel.market.api.response;

import java.util.List;

public record MarketListingResponse(
    String id,
    String assetClass,
    String exchange,
    String instrumentType,
    String productForm,
    String marketType,
    String market,
    String symbol,
    String displayName,
    String baseSymbol,
    String quoteSymbol,
    String dataProvider,
    String currency,
    List<String> supportedTimeframes
) {
}
