package wcwdfu.weasel.batch.binance.audit.execution;

import wcwdfu.weasel.market.symbol.domain.MarketType;

public record HistoricalSymbolKey(MarketType marketType, String symbol) {
}
