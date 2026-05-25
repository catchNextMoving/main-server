package wcwdfu.weasel.search.api.response;

public record ChartSearchResultWindowResponse(
    long startTime,
    long endTime,
    Integer windowBars
) {
}
