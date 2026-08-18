package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.dto.KlineCandlePartitionEnsureRequest;
import wcwdfu.weasel.batch.binance.ingestion.KlineCandlePartitionManager;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationService;

@Configuration
public class BinanceCandleProcessingStepConfig {

    @Bean
    Step ensureCandlePartitionsStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        KlineCandlePartitionManager partitionManager
    ) {
        return new StepBuilder("ensureCandlePartitionsStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                KlineCandlePartitionEnsureRequest request = KlineCandlePartitionEnsureRequest.from(environment);
                int ensuredMonthCount = partitionManager.ensureMonthlyPartitions(
                    request.startMonth(),
                    request.endMonth()
                );
                contribution.getStepExecution().getExecutionContext()
                    .putInt("ensuredMonthCount", ensuredMonthCount);
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step aggregateKlineCandlesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        KlineCandleAggregationService aggregationService
    ) {
        return new StepBuilder("aggregateKlineCandlesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                KlineCandleAggregationResult result = aggregationService.aggregate(
                    KlineCandleAggregationRequest.from(environment)
                );
                contribution.getStepExecution().getExecutionContext()
                    .putInt("affectedRowCount", result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step generateChartWindowFeaturesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        ChartWindowFeatureGenerationService featureGenerationService
    ) {
        return new StepBuilder("generateChartWindowFeaturesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                ChartWindowFeatureGenerationResult result = featureGenerationService.generate(
                    ChartWindowFeatureGenerationRequest.from(environment)
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt("selectedSymbolCount", result.selectedSymbolCount());
                context.putLong("generatedWindowCount", result.generatedWindowCount());
                context.putLong("affectedRowCount", result.affectedRowCount());
                context.putLong("skippedWindowCount", result.skippedWindowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
