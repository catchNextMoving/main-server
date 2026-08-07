package wcwdfu.weasel.market.service;

import java.util.List;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketType;

final class MarketListings {

    private static final List<String> QUOTE_SUFFIXES = List.of("USDT", "USDC", "BUSD", "BTC", "ETH", "BNB", "USD");

    private MarketListings() {
    }

    static String listingId(MarketSymbol symbol) {
        return symbol.getListingId();
    }

    static String market(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES, COIN_M_FUTURES -> "futures";
        };
    }

    static String displayName(MarketSymbol symbol) {
        if (
            symbol.getDisplayName() != null
                && !symbol.getDisplayName().equalsIgnoreCase(symbol.getSymbol())
        ) {
            return symbol.getDisplayName();
        }
        if (!"BINANCE".equals(symbol.getExchangeCode())) {
            return symbol.getDisplayName() == null ? symbol.getSymbol() : symbol.getDisplayName();
        }
        SymbolParts symbolParts = symbolParts(symbol);
        String baseDisplay = symbolParts.quoteSymbol() == null
            ? symbol.getSymbol()
            : symbolParts.baseSymbol() + "/" + symbolParts.quoteSymbol();
        return symbol.getMarketType() == MarketType.SPOT ? baseDisplay : baseDisplay + " Perp";
    }

    static SymbolParts symbolParts(MarketSymbol symbol) {
        if (symbol.getBaseAsset() != null && symbol.getQuoteAsset() != null) {
            return new SymbolParts(symbol.getBaseAsset(), symbol.getQuoteAsset());
        }

        String token = symbol.getSymbol();
        for (String suffix : QUOTE_SUFFIXES) {
            if (token.endsWith(suffix) && token.length() > suffix.length()) {
                return new SymbolParts(token.substring(0, token.length() - suffix.length()), suffix);
            }
        }
        return new SymbolParts(token, null);
    }

    record SymbolParts(
        String baseSymbol,
        String quoteSymbol
    ) {
    }
}
