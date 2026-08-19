package wcwdfu.weasel.admin.batch.api.request;

import java.time.LocalDate;
import java.util.List;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record AdminManualDailyBatchRequest(
    LocalDate targetDay,
    List<MarketType> marketTypes,
    List<String> sourceIntervals,
    List<String> symbols,
    String reason
) {
}
