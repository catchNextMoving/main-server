package wcwdfu.weasel.batch.binance.audit.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.ARCHIVE_AVAILABLE_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.ARCHIVE_CATALOG_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.DATABASE_PRESENT_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.MISSING_SYMBOL_COUNT;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditRequest;
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditResult;
import wcwdfu.weasel.batch.binance.audit.execution.HistoricalDayAuditService;

@Configuration
public class HistoricalDayAuditStepConfig {

    @Bean
    Step auditHistoricalBinanceDayStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        HistoricalDayAuditService auditService
    ) {
        return new StepBuilder("auditHistoricalBinanceDayStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                HistoricalDayAuditResult result = auditService.audit(HistoricalDayAuditRequest.from(environment));
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt(ARCHIVE_CATALOG_SYMBOL_COUNT, result.archiveCatalogSymbolCount());
                context.putInt(ARCHIVE_AVAILABLE_SYMBOL_COUNT, result.archiveAvailableSymbolCount());
                context.putInt(DATABASE_PRESENT_SYMBOL_COUNT, result.databasePresentSymbolCount());
                context.putInt(MISSING_SYMBOL_COUNT, result.missingSymbolCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
