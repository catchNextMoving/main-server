package wcwdfu.weasel.search.domain;

import java.util.List;

public record ChartSearchInputPattern(
    String assetClass,
    String market,
    String symbol,
    String exchange,
    String timeframe,
    String instrumentType,
    String dataProvider,
    Integer pointCount,
    Double extractionConfidence,
    String extractionMethod,
    List<Object> points
) {
}
