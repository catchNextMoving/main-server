package wcwdfu.weasel.market.api.response;

import java.util.List;

public record MarketCatalogResponse(
    String defaultListingId,
    List<MarketCatalogAssetClassResponse> assetClasses,
    List<MarketCatalogExchangeResponse> exchanges,
    List<MarketCatalogInstrumentTypeResponse> instrumentTypes,
    List<MarketListingResponse> symbols
) {
}
