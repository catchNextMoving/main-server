package wcwdfu.weasel.batch.binance.ingestion;

import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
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
            .findByExchangeAndMarketTypeAndSymbol(
                Exchange.BINANCE.name(),
                marketType.name(),
                normalizedSymbol
            )
            .orElseGet(() -> marketSymbolRepository.saveAndFlush(new MarketSymbol(
                Exchange.BINANCE,
                marketType,
                normalizedSymbol,
                null,
                null,
                MarketSymbolStatus.UNKNOWN
            )));
    }

    public MarketSymbol findOrCreate(BinanceSymbolInfo symbolInfo) {
        return marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(
                Exchange.BINANCE.name(),
                symbolInfo.marketType().name(),
                symbolInfo.symbol()
            )
            .map(existing -> {
                if (symbolInfo.baseAsset() == null || symbolInfo.quoteAsset() == null) {
                    return existing;
                }
                existing.updateMetadata(symbolInfo.baseAsset(), symbolInfo.quoteAsset(), symbolInfo.status());
                return marketSymbolRepository.saveAndFlush(existing);
            })
            .orElseGet(() -> marketSymbolRepository.saveAndFlush(new MarketSymbol(
                Exchange.BINANCE,
                symbolInfo.marketType(),
                symbolInfo.symbol(),
                symbolInfo.baseAsset(),
                symbolInfo.quoteAsset(),
                symbolInfo.status()
            )));
    }
}
