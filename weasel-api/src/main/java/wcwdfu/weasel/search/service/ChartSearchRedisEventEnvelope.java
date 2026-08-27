package wcwdfu.weasel.search.service;

import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;

public record ChartSearchRedisEventEnvelope(
    Long userId,
    Long threadId,
    ChartSearchStreamEvent event
) {
}
