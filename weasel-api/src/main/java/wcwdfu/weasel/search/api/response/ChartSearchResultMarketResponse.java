package wcwdfu.weasel.search.api.response;

public record ChartSearchResultMarketResponse(
    String listingId,
    String exchange,
    String marketType,
    String market,
    String symbol,
    String displayName,
    String timeframe
) {
}
