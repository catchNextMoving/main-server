package wcwdfu.weasel.batch.binance.dto;

import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record KlineCandleAggregationRequest(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    String sourceInterval,
    List<String> targetIntervals,
    YearMonth startMonth,
    YearMonth endMonth
) {

    public static KlineCandleAggregationRequest from(Environment environment) {
        KlineCandleAggregationRequest request = new KlineCandleAggregationRequest(
            parseMarketTypes(environment),
            parseSymbols(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.get(environment, "source-interval", "5m"),
            BinanceJobProperties.getCsv(environment, "target-intervals", "target-interval", false, List.of("15m", "30m")),
            YearMonth.parse(BinanceJobProperties.getRequired(environment, "start-month")),
            YearMonth.parse(BinanceJobProperties.getRequired(environment, "end-month"))
        );
        if (request.startMonth().isAfter(request.endMonth())) {
            throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
        }
        if (request.targetIntervals().contains(request.sourceInterval())) {
            throw new IllegalArgumentException("target-intervals cannot contain source-interval.");
        }
        return request;
    }

    private static List<MarketType> parseMarketTypes(Environment environment) {
        return BinanceJobProperties.getOptionalCsv(environment, "market-types", "market-type", true).stream()
            .map(marketType -> MarketType.valueOf(marketType.replace('-', '_')))
            .toList();
    }

    private static List<String> parseSymbols(Environment environment) {
        List<String> symbols = BinanceJobProperties.getOptionalCsv(environment, "symbols", "symbol", true);
        if (symbols.size() == 1 && "ALL".equals(symbols.get(0))) {
            return List.of();
        }
        if (symbols.contains("ALL")) {
            throw new IllegalArgumentException("symbols=ALL cannot be combined with explicit symbols.");
        }
        return symbols;
    }
}
