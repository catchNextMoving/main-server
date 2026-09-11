package wcwdfu.weasel.batch.binance.daily;

import java.time.Clock;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties;

public record DailyMarketDataCoordinatorRequest(
    DailyMarketDataPipelineRequest pipelineRequest,
    int maxRunsPerExecution
) {

    public static DailyMarketDataCoordinatorRequest from(Environment environment) {
        return from(environment, Clock.systemUTC());
    }

    public static DailyMarketDataCoordinatorRequest from(Environment environment, Clock clock) {
        DailyMarketDataCoordinatorRequest request = new DailyMarketDataCoordinatorRequest(
            DailyMarketDataPipelineRequest.from(environment, clock),
            BinanceJobProperties.getInt(environment, "coordinator-max-runs", 3)
        );
        if (request.maxRunsPerExecution() < 2 || request.maxRunsPerExecution() > 31) {
            throw new IllegalArgumentException("coordinator-max-runs must be between 2 and 31.");
        }
        return request;
    }
}
