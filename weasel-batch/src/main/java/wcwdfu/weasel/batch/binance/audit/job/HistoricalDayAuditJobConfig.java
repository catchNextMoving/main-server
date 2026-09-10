package wcwdfu.weasel.batch.binance.audit.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Configuration
public class HistoricalDayAuditJobConfig {

    @Bean
    Job auditHistoricalBinanceDayJob(
        JobRepository jobRepository,
        @Qualifier("auditHistoricalBinanceDayStep") Step auditHistoricalBinanceDayStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.AUDIT_HISTORICAL_DAY_JOB, jobRepository)
            .start(auditHistoricalBinanceDayStep)
            .build();
    }
}
