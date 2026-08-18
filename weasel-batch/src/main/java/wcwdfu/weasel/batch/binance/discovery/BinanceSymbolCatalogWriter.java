package wcwdfu.weasel.batch.binance.discovery;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolLifecycleEventCandidate;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository;

@Component
@RequiredArgsConstructor
public class BinanceSymbolCatalogWriter {

    private final MarketSymbolRepository symbolRepository;
    private final MarketSymbolStatusHistoryRepository statusHistoryRepository;

    @Transactional
    public BinanceSymbolCatalogSyncResult synchronize(
        MarketType marketType,
        List<String> quoteAssets,
        List<BinanceSymbolInfo> observations,
        Instant observedAt,
        int missingObservationThreshold
    ) {
        List<MarketSymbol> existingSymbols = symbolRepository.findAllByExchangeAndMarketType(
            Exchange.BINANCE.name(),
            marketType.name()
        );
        Map<String, MarketSymbol> existingBySymbol = new HashMap<>();
        for (MarketSymbol existing : existingSymbols) {
            existingBySymbol.put(existing.getSymbol(), existing);
        }

        int createdCount = 0;
        int updatedCount = 0;
        int statusChangedCount = 0;
        List<BinanceSymbolLifecycleEventCandidate> lifecycleEvents = new ArrayList<>();

        for (BinanceSymbolInfo observation : observations) {
            MarketSymbol symbol = existingBySymbol.remove(observation.symbol());
            boolean created = symbol == null;
            MarketSymbolStatus previousStatus = created ? null : symbol.getStatus();
            if (created) {
                symbol = new MarketSymbol(
                    Exchange.BINANCE,
                    marketType,
                    observation.symbol(),
                    observation.baseAsset(),
                    observation.quoteAsset(),
                    observation.status()
                );
            }

            boolean statusChanged = symbol.observeProviderState(
                observation.baseAsset(),
                observation.quoteAsset(),
                observation.status(),
                observation.providerStatus(),
                observation.providerListedAt(),
                observation.providerDelistedAt(),
                observedAt
            );
            symbol = symbolRepository.save(symbol);

            if (created) {
                createdCount++;
                lifecycleEvents.add(new BinanceSymbolLifecycleEventCandidate(
                    symbol.getId(),
                    DailyMarketDataSymbolLifecycleEventType.NEW,
                    observedAt,
                    null
                ));
            } else {
                updatedCount++;
            }
            if (created || statusChanged) {
                statusHistoryRepository.save(new MarketSymbolStatusHistory(
                    symbol,
                    symbol.getStatus(),
                    symbol.getProviderStatus(),
                    observedAt
                ));
                statusChangedCount++;
            }
            if (symbol.getStatus() == MarketSymbolStatus.DELISTED
                && previousStatus != MarketSymbolStatus.DELISTED) {
                lifecycleEvents.add(new BinanceSymbolLifecycleEventCandidate(
                    symbol.getId(),
                    DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED,
                    observedAt,
                    DailyMarketDataSymbolLifecycleReasonCode.PROVIDER_STATUS_DELISTED
                ));
            }
        }

        int missingCount = 0;
        int delistedByAbsenceCount = 0;
        for (MarketSymbol missing : existingBySymbol.values()) {
            if (missing.getQuoteAsset() == null || !quoteAssets.contains(missing.getQuoteAsset())) {
                continue;
            }
            if (missing.getStatus() == MarketSymbolStatus.DELISTED) {
                continue;
            }
            missingCount++;
            boolean changedToDelisted = missing.recordMissingObservation(
                missingObservationThreshold,
                observedAt
            );
            symbolRepository.save(missing);
            if (changedToDelisted) {
                delistedByAbsenceCount++;
                statusChangedCount++;
                statusHistoryRepository.save(new MarketSymbolStatusHistory(
                    missing,
                    missing.getStatus(),
                    missing.getProviderStatus(),
                    observedAt
                ));
                lifecycleEvents.add(new BinanceSymbolLifecycleEventCandidate(
                    missing.getId(),
                    DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED,
                    observedAt,
                    DailyMarketDataSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CONFIRMED
                ));
            }
        }

        return new BinanceSymbolCatalogSyncResult(
            observations.size(),
            createdCount,
            updatedCount,
            statusChangedCount,
            missingCount,
            delistedByAbsenceCount,
            lifecycleEvents
        );
    }
}
