package wcwdfu.weasel.batch.binance.launch

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment

class BinanceJobParameterFactoryTest {
    @Test
    fun buildShouldIncludeRequestedJobRequestedAtAndOptionalCliParameters() {
        val environment = MockEnvironment()
            .withProperty("market-types", "SPOT,USD_M_FUTURES")
            .withProperty("symbols", "BTCUSDT,ETHUSDT")
            .withProperty("claim-size", "500")
            .withProperty("target-month", "2026-05")
            .withProperty("target-day", "2026-05-17")
            .withProperty("daily-ingestion-attempts-per-run", "2")
            .withProperty("daily-symbol-worker-count", "4")
            .withProperty("pipeline-failure-limit", "5")
            .withProperty("worker-count", "6")
            .withProperty("target-intervals", "15m,30m")
        val factory = BinanceJobParameterFactory(environment)

        val parameters = factory.build("aggregate-candles")

        Assertions.assertThat(parameters!!.getString("requestedJob")).isEqualTo("aggregate-candles")
        Assertions.assertThat(parameters.getString("triggerType")).isEqualTo("MANUAL")
        Assertions.assertThat(parameters.getLong("requestedAt")).isNotNull()
        Assertions.assertThat(parameters.getString("marketTypes")).isEqualTo("SPOT,USD_M_FUTURES")
        Assertions.assertThat(parameters.getString("symbols")).isEqualTo("BTCUSDT,ETHUSDT")
        Assertions.assertThat(parameters.getString("claimSize")).isEqualTo("500")
        Assertions.assertThat(parameters.getString("targetMonth")).isEqualTo("2026-05")
        Assertions.assertThat(parameters.getString("targetDay")).isEqualTo("2026-05-17")
        Assertions.assertThat(parameters.getString("dailyIngestionAttemptsPerRun")).isEqualTo("2")
        Assertions.assertThat(parameters.getString("dailySymbolWorkerCount")).isEqualTo("4")
        Assertions.assertThat(parameters.getString("pipelineFailureLimit")).isEqualTo("5")
        Assertions.assertThat(parameters.getString("workerCount")).isEqualTo("6")
        Assertions.assertThat(parameters.getString("targetIntervals")).isEqualTo("15m,30m")
    }

    @Test
    fun buildShouldTrimOptionalCliParameters() {
        val environment = MockEnvironment()
            .withProperty("symbol", " BTCUSDT ")
        val factory = BinanceJobParameterFactory(environment)

        val parameters = factory.build("ingest-one")

        Assertions.assertThat(parameters!!.getString("symbol")).isEqualTo("BTCUSDT")
    }

    @Test
    fun buildShouldIdentifyAutomaticDailyJobAndAllowExplicitTriggerOverride() {
        val automaticFactory = BinanceJobParameterFactory(MockEnvironment())
        val overrideFactory = BinanceJobParameterFactory(
            MockEnvironment().withProperty("trigger-type", "automatic")
        )

        Assertions.assertThat(automaticFactory.build("run-daily-pipeline")!!.getString("triggerType"))
            .isEqualTo("AUTOMATIC")
        Assertions.assertThat(overrideFactory.build("run-historical-month-recovery")!!.getString("triggerType"))
            .isEqualTo("AUTOMATIC")
    }
}
