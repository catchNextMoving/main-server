package wcwdfu.weasel.search.api.response;

import java.util.List;
import java.util.Map;

public record ChartSearchResultSetResponse(
    int resultCount,
    int chartPreviewLimit,
    List<ChartSearchResultItemResponse> results,
    Map<String, Object> summary
) {
}
