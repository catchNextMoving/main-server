package wcwdfu.weasel.admin.batch.api.request;

import java.util.List;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record AdminManualMonthlyRecoveryRequest(
    String targetMonth,
    List<MarketType> marketTypes,
    DailyMarketDataManualSymbolSelectionMode symbolSelectionMode,
    List<String> symbols,
    String reason
) {
}
