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
        YearMonth targetMonth = getOptionalYearMonth(environment, "target-month");
        YearMonth startMonth = getOptionalYearMonth(environment, "start-month");
        YearMonth endMonth = getOptionalYearMonth(environment, "end-month");
        if (targetMonth != null && (startMonth != null || endMonth != null)) {
            throw new IllegalArgumentException("target-month cannot be combined with start-month/end-month.");
        }
        if (targetMonth != null) {
            startMonth = targetMonth;
            endMonth = targetMonth;
        }
        if (startMonth == null || endMonth == null) {
            throw new IllegalArgumentException("target-month or start-month/end-month must be provided.");
        }

        KlineCandleAggregationRequest request = new KlineCandleAggregationRequest(
            BinanceJobProperties.getOptionalMarketTypes(environment),
            BinanceJobProperties.getOptionalSymbolFilter(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.get(environment, "source-interval", "5m"),
            BinanceJobProperties.getCsv(environment, "target-intervals", "target-interval", false, List.of("15m", "30m")),
            startMonth,
            endMonth
        );
        if (request.startMonth().isAfter(request.endMonth())) {
            throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
        }
        if (request.targetIntervals().contains(request.sourceInterval())) {
            throw new IllegalArgumentException("target-intervals cannot contain source-interval.");
        }
        return request;
    }

    private static YearMonth getOptionalYearMonth(Environment environment, String key) {
        String value = BinanceJobProperties.get(environment, key);
        if (value == null || value.isBlank()) {
            return null;
        }
        return YearMonth.parse(value.trim());
    }
}
