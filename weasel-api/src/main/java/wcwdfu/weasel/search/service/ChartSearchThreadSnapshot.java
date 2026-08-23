package wcwdfu.weasel.search.service;

import java.util.List;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;

public record ChartSearchThreadSnapshot(
    Long userId,
    List<ChartSearchStatusResponse> requests
) {
}
