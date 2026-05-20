package wcwdfu.weasel.batch.binance.dto;

import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceMonthlyDiscoveryRequest(
    MarketType marketType,
    List<String> symbols,
    List<String> intervals
) {

    public static BinanceMonthlyDiscoveryRequest from(Environment environment) {
        BinanceMonthlyDiscoveryRequest request = new BinanceMonthlyDiscoveryRequest(
            BinanceJobProperties.getEnum(environment, "market-type", MarketType.class),
            BinanceJobProperties.getCsv(environment, "symbols", "symbol", true),
            BinanceJobProperties.getCsv(environment, "intervals", "interval")
        );
        if (request.symbols().contains("ALL")) {
            throw new IllegalArgumentException("symbols=ALL is not supported yet.");
        }
        if (request.intervals().stream().anyMatch("ALL"::equalsIgnoreCase)) {
            throw new IllegalArgumentException("intervals=ALL is not supported yet.");
        }
        return request;
    }
}
