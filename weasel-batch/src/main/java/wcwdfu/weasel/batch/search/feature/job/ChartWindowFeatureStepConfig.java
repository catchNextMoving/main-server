package wcwdfu.weasel.batch.search.feature.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AFFECTED_ROW_COUNT;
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
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService;

@Configuration
public class ChartWindowFeatureStepConfig {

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
