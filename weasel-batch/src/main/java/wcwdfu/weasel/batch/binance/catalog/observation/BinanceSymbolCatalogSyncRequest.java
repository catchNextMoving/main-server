package wcwdfu.weasel.batch.binance.catalog.observation;

import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceSymbolCatalogSyncRequest(
    List<MarketType> marketTypes,
    List<String> quoteAssets,
    int missingObservationThreshold
) {

    public static BinanceSymbolCatalogSyncRequest from(Environment environment) {
        List<MarketType> marketTypes = BinanceJobProperties.getOptionalMarketTypes(environment);
        if (marketTypes.isEmpty()) {
            marketTypes = List.of(MarketType.SPOT, MarketType.USD_M_FUTURES);
        }
        List<String> quoteAssets = BinanceJobProperties.getOptionalCsv(
            environment,
            "quote-assets",
            "quote-asset",
            true
        );
        if (quoteAssets.isEmpty()) {
            quoteAssets = List.of("USDT");
        }

        BinanceSymbolCatalogSyncRequest request = new BinanceSymbolCatalogSyncRequest(
            marketTypes,
            quoteAssets,
            BinanceJobProperties.getInt(environment, "missing-observation-threshold", 3)
        );
        if (request.marketTypes().contains(MarketType.COIN_M_FUTURES)) {
            throw new IllegalArgumentException("COIN_M_FUTURES symbol catalog sync is not supported yet.");
        }
        if (request.missingObservationThreshold() < 1) {
            throw new IllegalArgumentException("missing-observation-threshold must be greater than zero.");
        }
        return request;
    }
}
