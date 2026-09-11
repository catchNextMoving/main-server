package wcwdfu.weasel.batch.binance.daily.execution;

import wcwdfu.weasel.market.symbol.domain.MarketType;

record DailySymbolPipelineTarget(
    Long symbolRunId,
    MarketType marketType,
    String symbol
) {
}
