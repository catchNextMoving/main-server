package wcwdfu.weasel.market.api.response;

import java.util.List;

public record MarketCatalogExchangeResponse(
    String id,
    String label,
    List<String> assetClasses
) {
}
