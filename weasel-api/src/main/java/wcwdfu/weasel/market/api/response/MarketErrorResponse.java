package wcwdfu.weasel.market.api.response;

import java.util.Map;

public record MarketErrorResponse(
    String code,
    String message,
    Map<String, Object> details
) {
}
