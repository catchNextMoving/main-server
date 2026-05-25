package wcwdfu.weasel.search.api.response;

import java.math.BigDecimal;
import java.util.Map;

public record ChartSearchResultItemResponse(
    int rank,
    double similarityScore,
    Double distance,
    ChartSearchResultMarketResponse market,
    ChartSearchResultWindowResponse window,
    ChartSearchResultOutcomeResponse outcome,
    ChartSearchResultChartTargetResponse chartTarget,
    Map<String, Object> previewFeature
) {
}
