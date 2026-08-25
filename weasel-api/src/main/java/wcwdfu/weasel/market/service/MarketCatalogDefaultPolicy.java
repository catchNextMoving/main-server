package wcwdfu.weasel.market.service;

import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;

@Component
public class MarketCatalogDefaultPolicy {

    private static final String DEFAULT_ASSET_CLASS = "crypto";
    private static final String DEFAULT_EXCHANGE = "BINANCE";
    private static final String DEFAULT_MARKET_TYPE = "USD_M_FUTURES";
    private static final String DEFAULT_SYMBOL = "BTCUSDT";
    private static final String DEFAULT_INSTRUMENT_TYPE = "perpetual_future";

    public String resolveListingId(List<MarketSymbol> symbols) {
        return symbols.stream()
            .filter(symbol -> DEFAULT_ASSET_CLASS.equals(symbol.getAssetClass()))
            .filter(symbol -> DEFAULT_EXCHANGE.equals(symbol.getExchangeCode()))
            .filter(symbol -> DEFAULT_MARKET_TYPE.equals(symbol.getMarketTypeCode()))
            .filter(symbol -> DEFAULT_SYMBOL.equals(symbol.getSymbol()))
            .filter(symbol -> DEFAULT_INSTRUMENT_TYPE.equals(symbol.getInstrumentType()))
            .filter(symbol -> symbol.getStatus() == MarketSymbolStatus.TRADING)
            .map(MarketSymbol::getListingId)
            .sorted(Comparator.naturalOrder())
            .findFirst()
            .orElse(null);
    }
}
