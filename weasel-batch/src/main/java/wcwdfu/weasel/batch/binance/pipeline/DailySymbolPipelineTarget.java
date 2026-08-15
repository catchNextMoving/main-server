package wcwdfu.weasel.batch.binance.pipeline;

import wcwdfu.weasel.market.symbol.domain.MarketType;

record DailySymbolPipelineTarget(
    Long symbolRunId,
    MarketType marketType,
    String symbol
) {
}
