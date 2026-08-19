package wcwdfu.weasel.admin.batch.api.request;

import java.time.LocalDate;
import java.util.List;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record AdminManualDailyBatchRequest(
    LocalDate targetDay,
    List<MarketType> marketTypes,
    List<String> sourceIntervals,
    DailyMarketDataManualSymbolSelectionMode symbolSelectionMode,
    List<String> symbols,
    String reason
) {
}
