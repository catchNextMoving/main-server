package wcwdfu.weasel.search.api.response;

import java.math.BigDecimal;

public record ChartSearchResultOutcomeResponse(
    BigDecimal afterReturn1,
    BigDecimal afterReturn3,
    BigDecimal afterReturn7,
    BigDecimal maxRunup,
    BigDecimal maxDrawdown
) {
}
