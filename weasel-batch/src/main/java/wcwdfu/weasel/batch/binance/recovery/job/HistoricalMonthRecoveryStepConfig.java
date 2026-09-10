package wcwdfu.weasel.batch.binance.recovery.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AFFECTED_FEATURE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AGGREGATED_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.CATALOG_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.COMPLETED_TASK_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.FAILED_TASK_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.GENERATED_FEATURE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.IMPORTED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.MANUAL_REQUEST_ID;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.MONTH_SOURCE_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SKIPPED_FEATURE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SOURCE_CANDLE_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SOURCE_INCOMPLETE_TASK_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.TASK_COUNT;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult;
import wcwdfu.weasel.batch.binance.recovery.execution.HistoricalMonthRecoveryPipelineService;

@Configuration
public class HistoricalMonthRecoveryStepConfig {

    @Bean
    Step runHistoricalMonthRecoveryStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        HistoricalMonthRecoveryPipelineService pipelineService,
        ManualMonthlyRecoveryRequestFactory requestFactory
    ) {
        return new StepBuilder("runHistoricalMonthRecoveryStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                String requestId = contribution.getStepExecution().getJobExecution()
                    .getJobParameters().getString(MANUAL_REQUEST_ID);
                HistoricalMonthRecoveryResult result = pipelineService.run(
                    requestId == null ? HistoricalMonthRecoveryRequest.from(environment)
                        : requestFactory.monthlyRequest(Long.valueOf(requestId))
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt(CATALOG_SYMBOL_COUNT, result.catalogSymbolCount());
                context.putInt(MONTH_SOURCE_SYMBOL_COUNT, result.monthSourceSymbolCount());
                context.putInt(TASK_COUNT, result.taskCount());
                context.putInt(COMPLETED_TASK_COUNT, result.completedTaskCount());
                context.putInt(FAILED_TASK_COUNT, result.failedTaskCount());
                context.putInt(SOURCE_INCOMPLETE_TASK_COUNT, result.sourceIncompleteTaskCount());
                context.putInt(IMPORTED_FILE_COUNT, result.importedFileCount());
                context.putLong(SOURCE_CANDLE_ROW_COUNT, result.sourceCandleRowCount());
                context.putInt(AGGREGATED_ROW_COUNT, result.aggregatedRowCount());
                context.putLong(GENERATED_FEATURE_COUNT, result.generatedFeatureCount());
                context.putLong(AFFECTED_FEATURE_COUNT, result.affectedFeatureCount());
                context.putLong(SKIPPED_FEATURE_COUNT, result.skippedFeatureCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
