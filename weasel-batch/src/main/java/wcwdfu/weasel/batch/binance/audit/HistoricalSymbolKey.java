package wcwdfu.weasel.batch.binance.audit;

import wcwdfu.weasel.market.symbol.domain.MarketType;

public record HistoricalSymbolKey(MarketType marketType, String symbol) {
}
