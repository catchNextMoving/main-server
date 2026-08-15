package wcwdfu.weasel.batch.binance.discovery;

import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.batch.binance.infra.BinanceExchangeInfoClient;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
public class BinanceSymbolCatalogSyncService {

    private static final Logger log = LoggerFactory.getLogger(BinanceSymbolCatalogSyncService.class);

    private final BinanceExchangeInfoClient exchangeInfoClient;
    private final BinanceSymbolCatalogWriter catalogWriter;

    public BinanceSymbolCatalogSyncService(
        BinanceExchangeInfoClient exchangeInfoClient,
        BinanceSymbolCatalogWriter catalogWriter
    ) {
        this.exchangeInfoClient = exchangeInfoClient;
        this.catalogWriter = catalogWriter;
    }

    public BinanceSymbolCatalogSyncResult synchronize(BinanceSymbolCatalogSyncRequest request) {
        BinanceSymbolCatalogSyncResult total = BinanceSymbolCatalogSyncResult.empty();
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
            Instant observedAt = Instant.now();
            BinanceSymbolCatalogSyncResult result = catalogWriter.synchronize(
                marketType,
                request.quoteAssets(),
                observations,
                observedAt,
                request.missingObservationThreshold()
            );
            total = total.plus(result);
            log.info(
                "Synchronized Binance symbol catalog. marketType={}, quoteAssets={}, observedSymbolCount={}, createdSymbolCount={}, updatedSymbolCount={}, statusChangedSymbolCount={}, missingSymbolCount={}, delistedByAbsenceCount={}",
                marketType,
                request.quoteAssets(),
                result.observedSymbolCount(),
                result.createdSymbolCount(),
                result.updatedSymbolCount(),
                result.statusChangedSymbolCount(),
                result.missingSymbolCount(),
                result.delistedByAbsenceCount()
            );
        }
        return total;
    }
}
