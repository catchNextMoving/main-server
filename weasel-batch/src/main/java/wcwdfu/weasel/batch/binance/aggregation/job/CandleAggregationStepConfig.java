package wcwdfu.weasel.batch.binance.aggregation.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AFFECTED_ROW_COUNT;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult;
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;

@Configuration
public class CandleAggregationStepConfig {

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
}
