package wcwdfu.weasel.market.api.response;

public record MarketCatalogInstrumentTypeResponse(
    String id,
    String label,
    String assetClass,
    String exchange,
    String productForm,
    String market
) {
}
