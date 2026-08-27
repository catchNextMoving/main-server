package wcwdfu.weasel.market.collection.observability;

import java.util.Arrays;

public enum BinanceBatchOption {
    MARKET_TYPE("market-type"),
    MARKET_TYPES("market-types"),
    SYMBOL("symbol"),
    SYMBOLS("symbols"),
    QUOTE_ASSET("quote-asset"),
    QUOTE_ASSETS("quote-assets"),
    INTERVAL("interval"),
    INTERVALS("intervals"),
    PERIOD_TYPE("period-type"),
    PERIOD_START("period-start"),
    LIMIT("limit"),
    CLAIM_SIZE("claim-size"),
    MAX_INGESTION_ATTEMPTS("max-ingestion-attempts"),
    INGESTION_LEASE_MINUTES("ingestion-lease-minutes"),
    INGESTION_RETRY_DELAY_MINUTES("ingestion-retry-delay-minutes"),
    DAILY_INGESTION_ATTEMPTS_PER_RUN("daily-ingestion-attempts-per-run"),
    MAX_SYMBOLS("max-symbols"),
    STATUS("status"),
    STATUSES("statuses"),
    TARGET_MONTH("target-month"),
    START_MONTH("start-month"),
    END_MONTH("end-month"),
    TARGET_DAY("target-day"),
    START_DAY("start-day"),
    END_DAY("end-day"),
    SOURCE_INTERVAL("source-interval"),
    TARGET_INTERVAL("target-interval"),
    TARGET_INTERVALS("target-intervals"),
    WINDOW_SIZE("window-size"),
    WINDOW_SIZES("window-sizes"),
    WORKER_COUNT("worker-count"),
    FEATURE_VERSION("feature-version"),
    MISSING_OBSERVATION_THRESHOLD("missing-observation-threshold"),
    SOURCE_DELAY_WARNING_ATTEMPTS("source-delay-warning-attempts"),
    SOURCE_STALE_ATTEMPTS("source-stale-attempts"),
    PIPELINE_FAILURE_LIMIT("pipeline-failure-limit"),
    SOURCE_CHECK_RETRY_MINUTES("source-check-retry-minutes"),
    SOURCE_CHECK_WORKER_COUNT("source-check-worker-count"),
    DAILY_SYMBOL_WORKER_COUNT("daily-symbol-worker-count"),
    DAILY_PIPELINE_LEASE_MINUTES("daily-pipeline-lease-minutes"),
    FEATURE_INTERVAL("feature-interval"),
    FEATURE_INTERVALS("feature-intervals"),
    FEATURE_WINDOW_SIZE("feature-window-size"),
    FEATURE_WINDOW_SIZES("feature-window-sizes"),
    COORDINATOR_MAX_RUNS("coordinator-max-runs"),
    MANUAL_REQUEST_ID("manual-request-id");

    private final String propertyName;
    private final String parameterName;

    BinanceBatchOption(String propertyName) {
        this.propertyName = propertyName;
        String[] tokens = propertyName.split("-");
        this.parameterName = tokens[0] + Arrays.stream(tokens)
            .skip(1)
            .map(token -> Character.toUpperCase(token.charAt(0)) + token.substring(1))
            .reduce("", String::concat);
    }

    public String propertyName() {
        return propertyName;
    }

    public String parameterName() {
        return parameterName;
    }
}
