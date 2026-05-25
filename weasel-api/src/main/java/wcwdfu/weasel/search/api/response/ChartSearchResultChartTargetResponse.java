package wcwdfu.weasel.search.api.response;

public record ChartSearchResultChartTargetResponse(
    String listingId,
    String timeframe,
    long startTime,
    long endTime,
    long highlightStartTime,
    long highlightEndTime
) {
}
