package wcwdfu.weasel.batch.binance.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AFFECTED_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.ENSURED_MONTH_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.GENERATED_WINDOW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SELECTED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SKIPPED_WINDOW_COUNT;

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
                    .putInt(ENSURED_MONTH_COUNT, ensuredMonthCount);
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step aggregateKlineCandlesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        KlineCandleAggregationService aggregationService,
        KlineCandlePartitionManager partitionManager
    ) {
        return new StepBuilder("aggregateKlineCandlesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                KlineCandleAggregationRequest request = KlineCandleAggregationRequest.from(environment);
                if ("1d".equals(request.sourceInterval())) {
                    partitionManager.ensureDailyDerivedPartitions(request.rangeStartInclusive(), request.rangeEndExclusive());
                }
                KlineCandleAggregationResult result = aggregationService.aggregate(request);
                contribution.getStepExecution().getExecutionContext()
                    .putInt(AFFECTED_ROW_COUNT, result.affectedRowCount());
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
                context.putInt(SELECTED_SYMBOL_COUNT, result.selectedSymbolCount());
                context.putLong(GENERATED_WINDOW_COUNT, result.generatedWindowCount());
                context.putLong(AFFECTED_ROW_COUNT, result.affectedRowCount());
                context.putLong(SKIPPED_WINDOW_COUNT, result.skippedWindowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
