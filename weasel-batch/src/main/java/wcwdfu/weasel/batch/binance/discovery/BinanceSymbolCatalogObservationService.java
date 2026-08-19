package wcwdfu.weasel.batch.binance.discovery;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogObservation;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.batch.binance.infra.BinanceExchangeInfoClient;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
@RequiredArgsConstructor
public class BinanceSymbolCatalogObservationService {

    private final BinanceExchangeInfoClient exchangeInfoClient;
    private final Clock clock;

    public List<BinanceSymbolCatalogObservation> observe(BinanceSymbolCatalogSyncRequest request) {
        List<BinanceSymbolCatalogObservation> observationsByMarket = new ArrayList<>();
        for (MarketType marketType : request.marketTypes()) {
            List<BinanceSymbolInfo> observations = exchangeInfoClient.listSymbols(
                marketType,
                request.quoteAssets()
            );
            if (observations.isEmpty()) {
                throw new IllegalStateException(
                    "Binance exchangeInfo returned no symbols for the configured catalog scope. marketType="
                        + marketType + ", quoteAssets=" + request.quoteAssets()
                );
            }
            observationsByMarket.add(new BinanceSymbolCatalogObservation(
                marketType,
                observations,
                Instant.now(clock)
            ));
        }
        return List.copyOf(observationsByMarket);
    }
}
