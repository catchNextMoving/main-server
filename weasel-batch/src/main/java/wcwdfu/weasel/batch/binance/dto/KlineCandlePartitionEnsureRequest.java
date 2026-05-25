package wcwdfu.weasel.batch.binance.dto;

import java.time.YearMonth;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;

public record KlineCandlePartitionEnsureRequest(
    YearMonth startMonth,
    YearMonth endMonth
) {

    public static KlineCandlePartitionEnsureRequest from(Environment environment) {
        KlineCandlePartitionEnsureRequest request = new KlineCandlePartitionEnsureRequest(
            YearMonth.parse(BinanceJobProperties.getRequired(environment, "start-month")),
            YearMonth.parse(BinanceJobProperties.getRequired(environment, "end-month"))
        );
        if (request.startMonth().isAfter(request.endMonth())) {
            throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
        }
        return request;
    }
}
