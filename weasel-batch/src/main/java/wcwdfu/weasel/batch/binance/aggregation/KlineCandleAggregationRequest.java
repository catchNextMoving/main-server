package wcwdfu.weasel.batch.binance.aggregation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record KlineCandleAggregationRequest(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    String sourceInterval,
    List<String> targetIntervals,
    BinancePeriodFilter periodFilter
) {

    public static KlineCandleAggregationRequest from(Environment environment) {
        KlineCandleAggregationRequest request = new KlineCandleAggregationRequest(
            BinanceJobProperties.getOptionalMarketTypes(environment),
            BinanceJobProperties.getOptionalSymbolFilter(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.get(environment, "source-interval", "5m"),
            BinanceJobProperties.getCsv(environment, "target-intervals", "target-interval", false, List.of("15m", "30m")),
            BinancePeriodFilter.from(environment, null)
        );
        if (!request.periodFilter().hasRange()) {
            throw new IllegalArgumentException(
                "target-month, start-month/end-month, target-day, or start-day/end-day must be provided."
            );
        }
        if (request.targetIntervals().contains(request.sourceInterval())) {
            throw new IllegalArgumentException("target-intervals cannot contain source-interval.");
        }
        return request;
    }

    public MarketDataPeriodType periodType() {
        return periodFilter.periodType();
    }

    public LocalDate rangeStartInclusive() {
        return periodFilter.periodStartInclusive();
    }

    public LocalDate rangeEndExclusive() {
        return periodFilter.periodEndExclusive();
    }

    public YearMonth startMonth() {
        return periodFilter.startMonth();
    }

    public YearMonth endMonth() {
        return periodFilter.endMonth();
    }

    public LocalDate startDay() {
        return periodFilter.startDay();
    }

    public LocalDate endDay() {
        return periodFilter.endDay();
    }
}
