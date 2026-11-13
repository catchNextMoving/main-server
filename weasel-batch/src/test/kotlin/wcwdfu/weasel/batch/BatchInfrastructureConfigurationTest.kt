package wcwdfu.weasel.batch

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.SimpleJob
import org.springframework.batch.core.repository.support.JdbcJobRepositoryFactoryBean
import org.springframework.batch.core.step.Step
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ConfigurableApplicationContext

@Tag("medium")
@SpringBootTest(properties = ["binance.ingestion.enabled=false"])
class BatchInfrastructureConfigurationTest @Autowired constructor(private val applicationContext: ConfigurableApplicationContext) {
    @Test
    fun jobRepositoryUsesJdbcMetadataInsteadOfResourcelessDefault() {
        val beanClassName = applicationContext.getBeanFactory()
            .getBeanDefinition("jobRepository")
            .getBeanClassName()

        Assertions.assertThat(beanClassName).isEqualTo(JdbcJobRepositoryFactoryBean::class.java.getName())
    }

    @Test
    fun useCaseConfigurationsPreserveRegisteredJobNamesAndStepOrder() {
        val expectedSteps = java.util.Map.ofEntries<String?, MutableList<String>?>(
            java.util.Map.entry<String?, MutableList<String>?>(
                "discoverMonthlyKlineJob",
                mutableListOf<String>("discoverMonthlyKlineStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "ingestPendingKlineJob",
                mutableListOf<String>("ingestPendingKlineStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "ingestSingleKlineFileJob",
                mutableListOf<String>("ingestSingleKlineFileStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "discoverAndIngestKlineJob",
                mutableListOf<String>("discoverMonthlyKlineStep", "ingestPendingKlineStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "ensureCandlePartitionsJob",
                mutableListOf<String>("ensureCandlePartitionsStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "aggregateKlineCandlesJob",
                mutableListOf<String>("aggregateKlineCandlesStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "generateChartWindowFeaturesJob",
                mutableListOf<String>("generateChartWindowFeaturesStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "runDailyMarketDataPipelineJob",
                mutableListOf<String>("prepareDailyMarketDataPipelineStep", "coordinateDailyMarketDataPipelinesStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "runManualDailyMarketDataPipelineJob",
                mutableListOf<String>("runManualDailyMarketDataPipelineStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "auditHistoricalBinanceDayJob",
                mutableListOf<String>("auditHistoricalBinanceDayStep")
            ),
            java.util.Map.entry<String?, MutableList<String>?>(
                "runHistoricalMonthRecoveryJob",
                mutableListOf<String>("runHistoricalMonthRecoveryStep")
            )
        )
        val jobs: MutableMap<String, Job> = applicationContext.getBeansOfType<Job>(Job::class.java)

        Assertions.assertThat<String?, Job?>(jobs).containsOnlyKeys(expectedSteps.keys)
        expectedSteps.forEach { (name: String?, steps: MutableList<String>?) ->
            Assertions.assertThat(jobs.get(name)!!.getName()).isEqualTo(name)
            Assertions.assertThat<Job?>(jobs.get(name)).isInstanceOf(SimpleJob::class.java)
            val job = jobs.get(name) as SimpleJob
            Assertions.assertThat<String?>(job.getStepNames()).containsExactlyElementsOf(steps)
            steps!!.forEach({ step: String ->
                Assertions.assertThat<Step?>(job.getStep(step)).isSameAs(applicationContext.getBean(step))
            })
        }
    }
}
