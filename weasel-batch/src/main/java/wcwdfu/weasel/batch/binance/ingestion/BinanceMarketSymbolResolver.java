package wcwdfu.weasel.batch.binance.ingestion;

import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Component
public class BinanceMarketSymbolResolver {

    private final MarketSymbolRepository marketSymbolRepository;

    public BinanceMarketSymbolResolver(MarketSymbolRepository marketSymbolRepository) {
        this.marketSymbolRepository = marketSymbolRepository;
    }

    public MarketSymbol findOrCreate(MarketType marketType, String symbol) {
        String normalizedSymbol = symbol.toUpperCase();
        return marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(Exchange.BINANCE, marketType, normalizedSymbol)
            .orElseGet(() -> marketSymbolRepository.saveAndFlush(new MarketSymbol(
                Exchange.BINANCE,
                marketType,
                normalizedSymbol,
                null,
                null,
                MarketSymbolStatus.UNKNOWN
            )));
    }
}
