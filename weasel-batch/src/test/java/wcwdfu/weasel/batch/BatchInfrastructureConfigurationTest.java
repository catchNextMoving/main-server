package wcwdfu.weasel.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.SimpleJob;
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;

@Tag("medium")
@SpringBootTest(properties = "binance.ingestion.enabled=false")
class BatchInfrastructureConfigurationTest {

    private final ConfigurableApplicationContext applicationContext;

    @Autowired
    BatchInfrastructureConfigurationTest(ConfigurableApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    @Test
    void jobRepositoryUsesJdbcMetadataInsteadOfResourcelessDefault() {
        String beanClassName = applicationContext.getBeanFactory()
            .getBeanDefinition("jobRepository")
            .getBeanClassName();

        assertThat(beanClassName).isEqualTo(JdbcJobRepositoryFactoryBean.class.getName());
    }

    @Test
    void useCaseConfigurationsPreserveRegisteredJobNamesAndStepOrder() {
        Map<String, List<String>> expectedSteps = Map.ofEntries(
            Map.entry("discoverMonthlyKlineJob", List.of("discoverMonthlyKlineStep")),
            Map.entry("ingestPendingKlineJob", List.of("ingestPendingKlineStep")),
            Map.entry("ingestSingleKlineFileJob", List.of("ingestSingleKlineFileStep")),
            Map.entry("discoverAndIngestKlineJob", List.of("discoverMonthlyKlineStep", "ingestPendingKlineStep")),
            Map.entry("ensureCandlePartitionsJob", List.of("ensureCandlePartitionsStep")),
            Map.entry("aggregateKlineCandlesJob", List.of("aggregateKlineCandlesStep")),
            Map.entry("generateChartWindowFeaturesJob", List.of("generateChartWindowFeaturesStep")),
            Map.entry("runDailyMarketDataPipelineJob",
                List.of("prepareDailyMarketDataPipelineStep", "coordinateDailyMarketDataPipelinesStep")),
            Map.entry("runManualDailyMarketDataPipelineJob", List.of("runManualDailyMarketDataPipelineStep")),
            Map.entry("auditHistoricalBinanceDayJob", List.of("auditHistoricalBinanceDayStep")),
            Map.entry("runHistoricalMonthRecoveryJob", List.of("runHistoricalMonthRecoveryStep"))
        );
        Map<String, Job> jobs = applicationContext.getBeansOfType(Job.class);

        assertThat(jobs).containsOnlyKeys(expectedSteps.keySet());
        expectedSteps.forEach((name, steps) -> {
            assertThat(jobs.get(name).getName()).isEqualTo(name);
            assertThat(jobs.get(name)).isInstanceOf(SimpleJob.class);
            SimpleJob job = (SimpleJob) jobs.get(name);
            assertThat(job.getStepNames()).containsExactlyElementsOf(steps);
            steps.forEach(step -> assertThat(job.getStep(step)).isSameAs(applicationContext.getBean(step)));
        });
    }
}
