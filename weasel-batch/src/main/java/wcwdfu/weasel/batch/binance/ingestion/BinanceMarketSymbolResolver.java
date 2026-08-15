package wcwdfu.weasel.batch.binance.ingestion;

import java.time.Instant;
import java.util.Locale;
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
        String normalizedSymbol = symbol.toUpperCase(Locale.ROOT);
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
        Instant observedAt = Instant.now();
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
                existing.observeProviderState(
                    symbolInfo.baseAsset(),
                    symbolInfo.quoteAsset(),
                    symbolInfo.status(),
                    symbolInfo.providerStatus(),
                    symbolInfo.providerListedAt(),
                    symbolInfo.providerDelistedAt(),
                    observedAt
                );
                return marketSymbolRepository.saveAndFlush(existing);
            })
            .orElseGet(() -> {
                MarketSymbol created = new MarketSymbol(
                    Exchange.BINANCE,
                    symbolInfo.marketType(),
                    symbolInfo.symbol(),
                    symbolInfo.baseAsset(),
                    symbolInfo.quoteAsset(),
                    symbolInfo.status()
                );
                created.observeProviderState(
                    symbolInfo.baseAsset(),
                    symbolInfo.quoteAsset(),
                    symbolInfo.status(),
                    symbolInfo.providerStatus(),
                    symbolInfo.providerListedAt(),
                    symbolInfo.providerDelistedAt(),
                    observedAt
                );
                return marketSymbolRepository.saveAndFlush(created);
            });
    }
}
