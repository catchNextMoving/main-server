package wcwdfu.weasel.batch.binance.dto;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.job.BinanceJobProperties;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeaturePolicy;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public record DailyMarketDataPipelineRequest(
    DailyKlineSourceCheckRequest sourceCheckRequest,
    int ingestionAttemptsPerRun,
    Duration ingestionLeaseDuration,
    Duration pipelineLeaseDuration,
    List<String> featureIntervals,
    List<Integer> featureWindowSizes,
    String featureVersion
) {

    public static DailyMarketDataPipelineRequest from(Environment environment) {
        return from(environment, Clock.systemUTC());
    }

    public static DailyMarketDataPipelineRequest from(Environment environment, Clock clock) {
        DailyMarketDataPipelineRequest request = new DailyMarketDataPipelineRequest(
            DailyKlineSourceCheckRequest.from(environment, clock),
            BinanceJobProperties.getInt(environment, "daily-ingestion-attempts-per-run", 2),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 10)),
            Duration.ofMinutes(BinanceJobProperties.getInt(environment, "daily-pipeline-lease-minutes", 10)),
            BinanceJobProperties.getCsv(
                environment,
                "feature-intervals",
                "feature-interval",
                false,
                ChartWindowFeaturePolicy.SUPPORTED_INTERVALS
            ),
            BinanceJobProperties.getCsv(
                environment,
                "feature-window-sizes",
                "feature-window-size",
                false,
                ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES.stream().map(String::valueOf).toList()
            ).stream().map(Integer::parseInt).toList(),
            BinanceJobProperties.get(environment, "feature-version", "chart-window-v1")
        );
        request.validate();
        return request;
    }

    public ChartWindowFeatureGenerationRequest featureRequest(List<String> symbols) {
        return featureRequest(sourceCheckRequest.marketTypes(), symbols);
    }

    public ChartWindowFeatureGenerationRequest featureRequest(
        List<MarketType> marketTypes,
        List<String> symbols
    ) {
        ChartWindowFeatureGenerationRequest request = new ChartWindowFeatureGenerationRequest(
            marketTypes,
            symbols,
            sourceCheckRequest.quoteAssets(),
            featureIntervals,
            featureWindowSizes,
            1,
            featureVersion,
            sourceCheckRequest.targetDay().atStartOfDay().toInstant(ZoneOffset.UTC),
            sourceCheckRequest.targetDay().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        );
        ChartWindowFeatureGenerationRequest.validate(request);
        return request;
    }

    public DailyMarketDataPipelineRequest withTargetDay(java.time.LocalDate targetDay) {
        return new DailyMarketDataPipelineRequest(
            sourceCheckRequest.withTargetDay(targetDay),
            ingestionAttemptsPerRun,
            ingestionLeaseDuration,
            pipelineLeaseDuration,
            featureIntervals,
            featureWindowSizes,
            featureVersion
        );
    }

    private void validate() {
        List<String> sourceIntervals = sourceCheckRequest.intervals();
        if (sourceIntervals.size() != BinanceJobProperties.TARGET_INTERVALS.size()
            || !Set.copyOf(sourceIntervals).equals(Set.copyOf(BinanceJobProperties.TARGET_INTERVALS))) {
            throw new IllegalArgumentException(
                "run-daily-pipeline requires all source intervals: "
                    + String.join(",", BinanceJobProperties.TARGET_INTERVALS)
            );
        }
        if (ingestionAttemptsPerRun < 1 || ingestionAttemptsPerRun > 10) {
            throw new IllegalArgumentException("daily-ingestion-attempts-per-run must be between 1 and 10.");
        }
        if (ingestionLeaseDuration.isZero() || ingestionLeaseDuration.isNegative()) {
            throw new IllegalArgumentException("ingestion-lease-minutes must be greater than zero.");
        }
        if (pipelineLeaseDuration.isZero() || pipelineLeaseDuration.isNegative()) {
            throw new IllegalArgumentException("daily-pipeline-lease-minutes must be greater than zero.");
        }
        featureRequest(List.of("__VALIDATION__"));
    }
}
