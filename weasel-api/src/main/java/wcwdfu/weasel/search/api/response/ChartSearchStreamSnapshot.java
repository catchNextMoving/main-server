package wcwdfu.weasel.search.api.response;

import java.util.List;

public record ChartSearchStreamSnapshot(
    Long threadId,
    long serverTime,
    List<ChartSearchStatusResponse> requests
) {
}
