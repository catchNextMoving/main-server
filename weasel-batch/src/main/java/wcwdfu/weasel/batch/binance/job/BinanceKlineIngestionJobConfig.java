package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.service.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.service.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.service.BinanceKlineIngestionService;

@Configuration
public class BinanceKlineIngestionJobConfig {

    public static final String JOB_NAME = "binanceKlineIngestionJob";

    @Bean
    Job binanceKlineIngestionJob(JobRepository jobRepository, Step binanceKlineIngestionStep) {
        return new JobBuilder(JOB_NAME, jobRepository)
            .start(binanceKlineIngestionStep)
            .build();
    }

    @Bean
    Step binanceKlineIngestionStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinanceKlineIngestionService ingestionService
    ) {
        return new StepBuilder("binanceKlineIngestionStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinanceKlineIngestionRequest request = BinanceKlineIngestionRequest.from(environment);
                BinanceKlineIngestionResult result = ingestionService.ingest(request);
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putString("sourceUrl", result.sourceUrl());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("parsedRowCount", result.parsedRowCount());
                contribution.getStepExecution()
                    .getExecutionContext()
                    .putInt("affectedRowCount", result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
