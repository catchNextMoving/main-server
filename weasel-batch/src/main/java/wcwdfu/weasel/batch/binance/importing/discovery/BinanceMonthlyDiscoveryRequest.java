package wcwdfu.weasel.batch.binance.importing.discovery;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinanceMonthlyDiscoveryRequest(
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    Integer maxSymbols,
    BinancePeriodFilter periodFilter
) {

    public static BinanceMonthlyDiscoveryRequest from(Environment environment) {
        BinanceMonthlyDiscoveryRequest request = new BinanceMonthlyDiscoveryRequest(
            BinanceJobProperties.getEnumCsv(environment, "market-types", "market-type", MarketType.class),
            BinanceJobProperties.getCsv(environment, "symbols", "symbol", true),
            BinanceJobProperties.getCsv(environment, "quote-assets", "quote-asset", true, List.of("USDT")),
            BinanceJobProperties.getCsv(environment, "intervals", "interval"),
            BinanceJobProperties.getInteger(environment, "max-symbols"),
            BinancePeriodFilter.from(environment, MarketDataPeriodType.MONTHLY)
        );
        if (request.symbols().contains("ALL") && request.symbols().size() > 1) {
            throw new IllegalArgumentException("symbols=ALL cannot be combined with explicit symbols.");
        }
        BinanceJobProperties.validateExclusiveToken(
            request.intervals(),
            BinanceJobProperties.TARGET_INTERVALS_TOKEN,
            "intervals=TARGET cannot be combined with explicit intervals."
        );
        if (request.maxSymbols() != null && request.maxSymbols() < 1) {
            throw new IllegalArgumentException("max-symbols must be greater than zero.");
        }
        if (request.periodType() == MarketDataPeriodType.DAILY && !request.periodFilter().hasDayRange()) {
            throw new IllegalArgumentException("daily discovery requires target-day or start-day/end-day.");
        }
        return request;
    }

    public MarketDataPeriodType periodType() {
        return periodFilter.periodType();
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
