package wcwdfu.weasel.batch.binance.importing.pending;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter;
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
    BinancePeriodFilter periodFilter,
    int maxAttempts,
    Duration leaseDuration,
    Duration retryDelay
) {

    public static BinancePendingIngestionRequest from(Environment environment) {
        int limit = BinanceJobProperties.getInt(environment, "limit", 100);
        int claimSize = BinanceJobProperties.getInt(environment, "claim-size", 1);
        BinancePendingIngestionRequest request = new BinancePendingIngestionRequest(
            limit,
            claimSize,
            parseStatuses(environment),
            BinanceJobProperties.getOptionalMarketTypes(environment),
            BinanceJobProperties.getOptionalSymbolFilter(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            BinanceJobProperties.getOptionalIntervals(environment),
            BinancePeriodFilter.from(environment, null),
            BinanceJobProperties.getInt(environment, "max-ingestion-attempts", 3),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 10)),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-retry-delay-minutes", 30))
        );
        if (request.limit() < 1) {
            throw new IllegalArgumentException("limit must be greater than zero.");
        }
        if (request.claimSize() < 1) {
            throw new IllegalArgumentException("claim-size must be greater than zero.");
        }
        if (request.maxAttempts() < 1) {
            throw new IllegalArgumentException("max-ingestion-attempts must be greater than zero.");
        }
        if (request.leaseDuration().isZero() || request.leaseDuration().isNegative()) {
            throw new IllegalArgumentException("ingestion-lease-minutes must be greater than zero.");
        }
        if (request.retryDelay().isNegative()) {
            throw new IllegalArgumentException("ingestion-retry-delay-minutes must not be negative.");
        }
        return request;
    }

    private static List<MarketDataFileStatus> parseStatuses(Environment environment) {
        List<String> statuses = BinanceJobProperties.getOptionalCsv(environment, "statuses", "status", true);
        if (statuses.isEmpty()) {
            return List.of(MarketDataFileStatus.DISCOVERED, MarketDataFileStatus.FAILED);
        }
        List<MarketDataFileStatus> parsedStatuses = statuses.stream()
            .map(status -> MarketDataFileStatus.valueOf(status.replace('-', '_')))
            .toList();
        if (parsedStatuses.stream().anyMatch(status -> status == MarketDataFileStatus.IMPORTING
            || status == MarketDataFileStatus.IMPORTED
            || status == MarketDataFileStatus.SKIPPED)) {
            throw new IllegalArgumentException(
                "statuses may only contain DISCOVERED, DOWNLOADED, or FAILED; stale IMPORTING is recovered automatically."
            );
        }
        return parsedStatuses;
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
