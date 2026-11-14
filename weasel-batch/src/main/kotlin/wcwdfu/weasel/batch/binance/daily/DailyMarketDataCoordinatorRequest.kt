package wcwdfu.weasel.batch.binance.daily

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import java.time.Clock

@kotlin.jvm.JvmRecord
data class DailyMarketDataCoordinatorRequest(
    val pipelineRequest: DailyMarketDataPipelineRequest?,
    val maxRunsPerExecution: Int
) {
    companion object {
        @kotlin.jvm.JvmOverloads
        fun from(environment: Environment, clock: Clock? = Clock.systemUTC()): DailyMarketDataCoordinatorRequest {
            val request = DailyMarketDataCoordinatorRequest(
                DailyMarketDataPipelineRequest.from(environment, clock),
                BinanceJobProperties.getInt(environment, "coordinator-max-runs", 3)
            )
            require(!(request.maxRunsPerExecution < 2 || request.maxRunsPerExecution > 31)) { "coordinator-max-runs must be between 2 and 31." }
            return request
        }
    }
}
