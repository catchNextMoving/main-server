package wcwdfu.weasel.batch.binance.dto;

import java.util.List;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record BinancePendingIngestionRequest(
    int limit,
    int claimSize,
    List<MarketDataFileStatus> statuses,
    List<MarketType> marketTypes,
    List<String> symbols,
    List<String> quoteAssets,
    List<String> intervals
) {

    public static BinancePendingIngestionRequest from(Environment environment) {
        int limit = BinanceJobProperties.getInt(environment, "limit", 100);
        int claimSize = BinanceJobProperties.getInt(environment, "claim-size", Math.min(limit, 500));
        BinancePendingIngestionRequest request = new BinancePendingIngestionRequest(
            limit,
            claimSize,
            parseStatuses(environment),
            parseMarketTypes(environment),
            parseSymbols(environment),
            BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
            parseIntervals(environment)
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

    private static List<MarketType> parseMarketTypes(Environment environment) {
        List<String> marketTypes = BinanceJobProperties.getOptionalCsv(environment, "market-types", "market-type", true);
        return marketTypes.stream()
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

    private static List<String> parseIntervals(Environment environment) {
        List<String> intervals = BinanceJobProperties.getOptionalCsv(environment, "intervals", "interval", false);
        if (intervals.size() == 1 && "TARGET".equalsIgnoreCase(intervals.get(0))) {
            return List.of("TARGET");
        }
        if (intervals.stream().anyMatch("TARGET"::equalsIgnoreCase)) {
            throw new IllegalArgumentException("intervals=TARGET cannot be combined with explicit intervals.");
        }
        return intervals;
    }
}
