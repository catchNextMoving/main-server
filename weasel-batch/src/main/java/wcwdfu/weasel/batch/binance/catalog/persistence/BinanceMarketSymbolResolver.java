package wcwdfu.weasel.batch.binance.catalog.persistence;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Component
@RequiredArgsConstructor
public class BinanceMarketSymbolResolver {

    private final MarketSymbolRepository marketSymbolRepository;
    private final Clock clock;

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

    public MarketSymbol findOrCreateHistorical(MarketType marketType, String symbol, String quoteAsset) {
        String normalizedSymbol = symbol.toUpperCase(Locale.ROOT);
        String normalizedQuoteAsset = quoteAsset.toUpperCase(Locale.ROOT);
        if (!normalizedSymbol.endsWith(normalizedQuoteAsset)
            || normalizedSymbol.length() == normalizedQuoteAsset.length()) {
            throw new IllegalArgumentException("Historical symbol does not match quote asset: " + normalizedSymbol);
        }
        String baseAsset = normalizedSymbol.substring(0, normalizedSymbol.length() - normalizedQuoteAsset.length());
        return marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(
                Exchange.BINANCE.name(),
                marketType.name(),
                normalizedSymbol
            )
            .map(existing -> {
                if (existing.getBaseAsset() == null || existing.getQuoteAsset() == null) {
                    existing.updateMetadata(baseAsset, normalizedQuoteAsset, existing.getStatus());
                    return marketSymbolRepository.saveAndFlush(existing);
                }
                return existing;
            })
            .orElseGet(() -> marketSymbolRepository.saveAndFlush(new MarketSymbol(
                Exchange.BINANCE,
                marketType,
                normalizedSymbol,
                baseAsset,
                normalizedQuoteAsset,
                MarketSymbolStatus.UNKNOWN
            )));
    }

    public MarketSymbol findOrCreate(BinanceSymbolInfo symbolInfo) {
        Instant observedAt = Instant.now(clock);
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
