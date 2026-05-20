package wcwdfu.weasel.batch.binance.dto;

import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;

public record BinancePendingIngestionRequest(
    int limit
) {

    public static BinancePendingIngestionRequest from(Environment environment) {
        return new BinancePendingIngestionRequest(
            BinanceJobProperties.getInt(environment, "limit", 100)
        );
    }
}
