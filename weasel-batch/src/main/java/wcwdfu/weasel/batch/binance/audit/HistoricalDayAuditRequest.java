package wcwdfu.weasel.batch.binance.audit;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record HistoricalDayAuditRequest(
    LocalDate targetDay,
    List<MarketType> marketTypes,
    List<String> quoteAssets,
    int workerCount
) {

    public static HistoricalDayAuditRequest from(Environment environment) {
        return from(environment, Clock.systemUTC());
    }

    static HistoricalDayAuditRequest from(Environment environment, Clock clock) {
        String targetDayValue = BinanceJobProperties.get(environment, "target-day");
        if (targetDayValue == null || targetDayValue.isBlank()) {
            throw new IllegalArgumentException("target-day is required for historical day audit.");
        }

        List<MarketType> marketTypes = BinanceJobProperties.getOptionalMarketTypes(environment);
        if (marketTypes.isEmpty()) marketTypes = List.of(MarketType.SPOT, MarketType.USD_M_FUTURES);
        marketTypes = marketTypes.stream().distinct().toList();

        List<String> quoteAssets = BinanceJobProperties.getOptionalCsv(
            environment,
            "quote-assets",
            "quote-asset",
            true
        );
        if (quoteAssets.isEmpty()) quoteAssets = List.of("USDT");
        quoteAssets = quoteAssets.stream()
            .map(value -> value.toUpperCase(Locale.ROOT))
            .distinct()
            .toList();

        HistoricalDayAuditRequest request = new HistoricalDayAuditRequest(
            LocalDate.parse(targetDayValue.trim()),
            marketTypes,
            quoteAssets,
            BinanceJobProperties.getInt(environment, "worker-count", 16)
        );
        validate(request, LocalDate.now(clock.withZone(ZoneOffset.UTC)));
        return request;
    }

    private static void validate(HistoricalDayAuditRequest request, LocalDate currentUtcDay) {
        if (request.marketTypes().isEmpty() || request.quoteAssets().isEmpty()) {
            throw new IllegalArgumentException("Historical day audit scope must not be empty.");
        }
        if (request.marketTypes().contains(MarketType.COIN_M_FUTURES)) {
            throw new IllegalArgumentException("COIN_M_FUTURES historical day audit is not supported yet.");
        }
        if (!request.targetDay().isBefore(currentUtcDay)) {
            throw new IllegalArgumentException("target-day must be earlier than the current UTC day.");
        }
        if (request.workerCount() < 1 || request.workerCount() > 32) {
            throw new IllegalArgumentException("worker-count must be between 1 and 32.");
        }
    }
}
