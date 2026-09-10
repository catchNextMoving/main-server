package wcwdfu.weasel.batch.binance.partition;

import java.time.YearMonth;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;

public record KlineCandlePartitionEnsureRequest(
    YearMonth startMonth,
    YearMonth endMonth
) {

    public static KlineCandlePartitionEnsureRequest from(Environment environment) {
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

        KlineCandlePartitionEnsureRequest request = new KlineCandlePartitionEnsureRequest(
            startMonth,
            endMonth
        );
        if (request.startMonth().isAfter(request.endMonth())) {
            throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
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
