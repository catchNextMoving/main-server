package wcwdfu.weasel.batch.binance.catalog.observation;

import java.time.Instant;
import java.util.List;
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceSymbolCatalogObservation(
    MarketType marketType,
    List<BinanceSymbolInfo> symbols,
    Instant observedAt
) {

    public BinanceSymbolCatalogObservation {
        symbols = List.copyOf(symbols);
    }
}
