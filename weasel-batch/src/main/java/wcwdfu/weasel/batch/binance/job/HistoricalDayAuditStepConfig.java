package wcwdfu.weasel.batch.binance.job;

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
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditService;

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
                context.putInt("archiveCatalogSymbolCount", result.archiveCatalogSymbolCount());
                context.putInt("archiveAvailableSymbolCount", result.archiveAvailableSymbolCount());
                context.putInt("databasePresentSymbolCount", result.databasePresentSymbolCount());
                context.putInt("missingSymbolCount", result.missingSymbolCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
