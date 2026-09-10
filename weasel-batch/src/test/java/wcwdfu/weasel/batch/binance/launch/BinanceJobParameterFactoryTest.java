package wcwdfu.weasel.batch.binance.launch;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.mock.env.MockEnvironment;

class BinanceJobParameterFactoryTest {

    @Test
    void buildShouldIncludeRequestedJobRequestedAtAndOptionalCliParameters() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("market-types", "SPOT,USD_M_FUTURES")
            .withProperty("symbols", "BTCUSDT,ETHUSDT")
            .withProperty("claim-size", "500")
            .withProperty("target-month", "2026-05")
            .withProperty("target-day", "2026-05-17")
            .withProperty("daily-ingestion-attempts-per-run", "2")
            .withProperty("daily-symbol-worker-count", "4")
            .withProperty("pipeline-failure-limit", "5")
            .withProperty("worker-count", "6")
            .withProperty("target-intervals", "15m,30m");
        BinanceJobParameterFactory factory = new BinanceJobParameterFactory(environment);

        JobParameters parameters = factory.build("aggregate-candles");

        assertThat(parameters.getString("requestedJob")).isEqualTo("aggregate-candles");
        assertThat(parameters.getString("triggerType")).isEqualTo("MANUAL");
        assertThat(parameters.getLong("requestedAt")).isNotNull();
        assertThat(parameters.getString("marketTypes")).isEqualTo("SPOT,USD_M_FUTURES");
        assertThat(parameters.getString("symbols")).isEqualTo("BTCUSDT,ETHUSDT");
        assertThat(parameters.getString("claimSize")).isEqualTo("500");
        assertThat(parameters.getString("targetMonth")).isEqualTo("2026-05");
        assertThat(parameters.getString("targetDay")).isEqualTo("2026-05-17");
        assertThat(parameters.getString("dailyIngestionAttemptsPerRun")).isEqualTo("2");
        assertThat(parameters.getString("dailySymbolWorkerCount")).isEqualTo("4");
        assertThat(parameters.getString("pipelineFailureLimit")).isEqualTo("5");
        assertThat(parameters.getString("workerCount")).isEqualTo("6");
        assertThat(parameters.getString("targetIntervals")).isEqualTo("15m,30m");
    }

    @Test
    void buildShouldTrimOptionalCliParameters() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("symbol", " BTCUSDT ");
        BinanceJobParameterFactory factory = new BinanceJobParameterFactory(environment);

        JobParameters parameters = factory.build("ingest-one");

        assertThat(parameters.getString("symbol")).isEqualTo("BTCUSDT");
    }

    @Test
    void buildShouldIdentifyAutomaticDailyJobAndAllowExplicitTriggerOverride() {
        BinanceJobParameterFactory automaticFactory = new BinanceJobParameterFactory(new MockEnvironment());
        BinanceJobParameterFactory overrideFactory = new BinanceJobParameterFactory(
            new MockEnvironment().withProperty("trigger-type", "automatic")
        );

        assertThat(automaticFactory.build("run-daily-pipeline").getString("triggerType"))
            .isEqualTo("AUTOMATIC");
        assertThat(overrideFactory.build("run-historical-month-recovery").getString("triggerType"))
            .isEqualTo("AUTOMATIC");
    }
}
