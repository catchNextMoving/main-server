package wcwdfu.weasel.batch.binance.recovery;

import java.time.YearMonth;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

record HistoricalMonthRecoveryTarget(
    Long taskId,
    Long marketSymbolId,
    MarketType marketType,
    String symbol,
    YearMonth targetMonth,
    HistoricalMonthRecoveryStatus stage
) {
}
