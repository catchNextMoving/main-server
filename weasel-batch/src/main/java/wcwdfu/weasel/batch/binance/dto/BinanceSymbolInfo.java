package wcwdfu.weasel.batch.binance.dto;

import java.time.Instant;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceSymbolInfo(
    MarketType marketType,
    String symbol,
    String baseAsset,
    String quoteAsset,
    MarketSymbolStatus status,
    String providerStatus,
    Instant providerListedAt,
    Instant providerDelistedAt
) {
}
