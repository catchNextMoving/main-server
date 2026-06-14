package wcwdfu.weasel.market.service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketType;

final class MarketListings {

    private static final List<String> QUOTE_SUFFIXES = List.of("USDT", "USDC", "BUSD", "BTC", "ETH", "BNB", "USD");

    private MarketListings() {
    }

    static Optional<ListingKey> parseListingId(String listingId) {
        String normalized = listingId.toLowerCase(Locale.ROOT);

        if (normalized.startsWith("binance-spot-")) {
            return symbolToken(normalized, "binance-spot-")
                .map(symbol -> new ListingKey(Exchange.BINANCE, MarketType.SPOT, symbol));
        }

        if (normalized.startsWith("binance-perp-")) {
            return symbolToken(normalized, "binance-perp-")
                .map(symbol -> new ListingKey(Exchange.BINANCE, MarketType.USD_M_FUTURES, symbol));
        }

        if (normalized.startsWith("binance-coinm-perp-")) {
            return symbolToken(normalized, "binance-coinm-perp-")
                .map(symbol -> new ListingKey(Exchange.BINANCE, MarketType.COIN_M_FUTURES, symbol));
        }

        return Optional.empty();
    }

    static String listingId(MarketSymbol symbol) {
        String symbolToken = symbol.getSymbol().toLowerCase(Locale.ROOT);
        return switch (symbol.getMarketType()) {
            case SPOT -> "binance-spot-" + symbolToken;
            case USD_M_FUTURES -> "binance-perp-" + symbolToken;
            case COIN_M_FUTURES -> "binance-coinm-perp-" + symbolToken;
        };
    }

    static String instrumentType(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES, COIN_M_FUTURES -> "perpetual";
        };
    }

    static String market(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES, COIN_M_FUTURES -> "futures";
        };
    }

    static String displayName(MarketSymbol symbol) {
        SymbolParts symbolParts = symbolParts(symbol);
        String baseDisplay = symbolParts.quoteSymbol() == null
            ? symbol.getSymbol()
            : symbolParts.baseSymbol() + "/" + symbolParts.quoteSymbol();
        if (symbol.getMarketType() == MarketType.SPOT) {
            return baseDisplay;
        }
        return baseDisplay + " Perp";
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

    private static Optional<String> symbolToken(String listingId, String prefix) {
        String symbol = listingId.substring(prefix.length()).trim().toUpperCase(Locale.ROOT);
        if (symbol.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(symbol);
    }

    record ListingKey(
        Exchange exchange,
        MarketType marketType,
        String symbol
    ) {
    }

    record SymbolParts(
        String baseSymbol,
        String quoteSymbol
    ) {
    }
}
