package wcwdfu.weasel.batch.binance.dto;

import java.time.Instant;
import java.util.List;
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
