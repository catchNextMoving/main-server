package wcwdfu.weasel.batch.binance.job;

import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BinanceJobParameterFactory {

    private final Environment environment;

    public JobParameters build(String requestedJob) {
        JobParametersBuilder builder = new JobParametersBuilder()
            .addString("requestedJob", requestedJob)
            .addLong("requestedAt", System.currentTimeMillis());

        for (BinanceJobOption option : BinanceJobOption.values()) {
            addOptionalString(builder, option.parameterName(), BinanceJobProperties.get(environment, option.propertyName()));
        }
        return builder.toJobParameters();
    }

    private void addOptionalString(JobParametersBuilder builder, String key, String value) {
        if (value != null && !value.isBlank()) {
            builder.addString(key, value.trim());
        }
    }
}
