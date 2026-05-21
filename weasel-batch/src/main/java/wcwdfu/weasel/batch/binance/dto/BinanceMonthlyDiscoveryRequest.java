package wcwdfu.weasel.batch.binance.dto;

import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceMonthlyDiscoveryRequest(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    Integer maxSymbols
) {

    public static BinanceMonthlyDiscoveryRequest from(Environment environment) {
        BinanceMonthlyDiscoveryRequest request = new BinanceMonthlyDiscoveryRequest(
            BinanceJobProperties.getEnumCsv(environment, "market-types", "market-type", MarketType.class),
            BinanceJobProperties.getCsv(environment, "symbols", "symbol", true),
            BinanceJobProperties.getCsv(environment, "quote-assets", "quote-asset", true, List.of("USDT")),
            BinanceJobProperties.getCsv(environment, "intervals", "interval"),
            BinanceJobProperties.getInteger(environment, "max-symbols")
        );
        if (request.symbols().contains("ALL") && request.symbols().size() > 1) {
            throw new IllegalArgumentException("symbols=ALL cannot be combined with explicit symbols.");
        }
        boolean hasTargetIntervals = request.intervals().stream().anyMatch("TARGET"::equalsIgnoreCase);
        if (hasTargetIntervals && request.intervals().size() > 1) {
            throw new IllegalArgumentException("intervals=TARGET cannot be combined with explicit intervals.");
        }
        if (request.maxSymbols() != null && request.maxSymbols() < 1) {
            throw new IllegalArgumentException("max-symbols must be greater than zero.");
        }
        return request;
    }
}
