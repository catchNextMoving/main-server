package wcwdfu.weasel.batch.binance.importing.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AFFECTED_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.FAILED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.IMPORTED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.PARSED_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SELECTED_FILE_COUNT;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.importing.pending.BinancePendingIngestionRequest;
import wcwdfu.weasel.batch.binance.importing.pending.BinancePendingIngestionResult;
import wcwdfu.weasel.batch.binance.importing.pending.BinancePendingIngestionService;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionResult;
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService;

@Configuration
public class BinanceKlineIngestionStepConfig {

    @Bean
    Step ingestPendingKlineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinancePendingIngestionService pendingIngestionService
    ) {
        return new StepBuilder("ingestPendingKlineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinancePendingIngestionResult result = pendingIngestionService.ingest(
                    BinancePendingIngestionRequest.from(environment)
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt(SELECTED_FILE_COUNT, result.selectedFileCount());
                context.putInt(IMPORTED_FILE_COUNT, result.importedFileCount());
                context.putInt(FAILED_FILE_COUNT, result.failedFileCount());
                context.putInt(PARSED_ROW_COUNT, result.parsedRowCount());
                context.putInt(AFFECTED_ROW_COUNT, result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step ingestSingleKlineFileStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinanceKlineIngestionService ingestionService
    ) {
        return new StepBuilder("ingestSingleKlineFileStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinanceKlineIngestionResult result = ingestionService.ingest(
                    BinanceKlineIngestionRequest.from(environment)
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putString("sourceUrl", result.sourceUrl());
                context.putInt(PARSED_ROW_COUNT, result.parsedRowCount());
                context.putInt(AFFECTED_ROW_COUNT, result.affectedRowCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
