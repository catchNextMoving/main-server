package wcwdfu.weasel.batch.binance.dto;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinancePendingIngestionRequest(
    int limit,
    int claimSize,
    List<MarketDataFileStatus> statuses,
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals,
    BinancePeriodFilter periodFilter
) {

    public static BinancePendingIngestionRequest from(Environment environment) {
        int limit = BinanceJobProperties.getInt(environment, "limit", 100);
        int claimSize = BinanceJobProperties.getInt(environment, "claim-size", Math.min(limit, 500));
        BinancePendingIngestionRequest request = new BinancePendingIngestionRequest(
            limit,
            claimSize,
            parseStatuses(environment),
            BinanceJobProperties.getOptionalMarketTypes(environment),
            BinanceJobProperties.getOptionalSymbolFilter(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.getOptionalIntervals(environment),
            BinancePeriodFilter.from(environment, null)
        );
        if (request.limit() < 1) {
            throw new IllegalArgumentException("limit must be greater than zero.");
        }
        if (request.claimSize() < 1) {
            throw new IllegalArgumentException("claim-size must be greater than zero.");
        }
        return request;
    }

    private static List<MarketDataFileStatus> parseStatuses(Environment environment) {
        List<String> statuses = BinanceJobProperties.getOptionalCsv(environment, "statuses", "status", true);
        if (statuses.isEmpty()) {
            return List.of(MarketDataFileStatus.DISCOVERED);
        }
        return statuses.stream()
            .map(status -> MarketDataFileStatus.valueOf(status.replace('-', '_')))
            .toList();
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
