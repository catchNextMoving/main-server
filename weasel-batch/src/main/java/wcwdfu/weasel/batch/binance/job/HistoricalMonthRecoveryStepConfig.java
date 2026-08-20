package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryPipelineService;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult;

@Configuration
public class HistoricalMonthRecoveryStepConfig {

    @Bean
    Step runHistoricalMonthRecoveryStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        HistoricalMonthRecoveryPipelineService pipelineService
    ) {
        return new StepBuilder("runHistoricalMonthRecoveryStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                HistoricalMonthRecoveryResult result = pipelineService.run(
                    HistoricalMonthRecoveryRequest.from(environment)
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt("catalogSymbolCount", result.catalogSymbolCount());
                context.putInt("monthSourceSymbolCount", result.monthSourceSymbolCount());
                context.putInt("taskCount", result.taskCount());
                context.putInt("completedTaskCount", result.completedTaskCount());
                context.putInt("failedTaskCount", result.failedTaskCount());
                context.putInt("sourceIncompleteTaskCount", result.sourceIncompleteTaskCount());
                context.putInt("importedFileCount", result.importedFileCount());
                context.putLong("sourceCandleRowCount", result.sourceCandleRowCount());
                context.putInt("aggregatedRowCount", result.aggregatedRowCount());
                context.putLong("generatedFeatureCount", result.generatedFeatureCount());
                context.putLong("affectedFeatureCount", result.affectedFeatureCount());
                context.putLong("skippedFeatureCount", result.skippedFeatureCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
