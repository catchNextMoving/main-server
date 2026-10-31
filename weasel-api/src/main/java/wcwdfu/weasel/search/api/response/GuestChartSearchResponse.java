package wcwdfu.weasel.search.api.response;

import java.util.List;
import java.util.Map;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;

public record GuestChartSearchResponse(
    String requestId,
    String status,
    ChartSearchInputPattern inputPattern,
    Map<String, Object> resultSet,
    String errorCode,
    List<String> missingFields,
    List<Map<String, Object>> warnings
) { }
