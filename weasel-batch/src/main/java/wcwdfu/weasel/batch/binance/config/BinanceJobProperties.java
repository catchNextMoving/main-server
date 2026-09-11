package wcwdfu.weasel.batch.binance.config;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public final class BinanceJobProperties {

    public static final String ALL_SYMBOLS = "ALL";
    public static final String TARGET_INTERVALS_TOKEN = "TARGET";
    public static final List<String> TARGET_INTERVALS = List.of("5m", "1h", "1d");

    private BinanceJobProperties() {
    }

    public static String getRequired(Environment environment, String key) {
        String value = get(environment, key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required property: " + key);
        }
        return value.trim();
    }

    public static String get(Environment environment, String key) {
        String value = environment.getProperty(key);
        if (value != null) {
            return value;
        }
        return environment.getProperty("binance.ingestion." + key);
    }

    public static String get(Environment environment, String key, String defaultValue) {
        String value = get(environment, key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return value.trim();
    }

    public static int getInt(Environment environment, String key, int defaultValue) {
        String value = get(environment, key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return Integer.parseInt(value.trim());
    }

    public static Integer getInteger(Environment environment, String key) {
        String value = get(environment, key);
        if (value == null || value.isBlank()) {
            return null;
        }
        return Integer.parseInt(value.trim());
    }

    public static boolean getBoolean(Environment environment, String key, boolean defaultValue) {
        String value = get(environment, key);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return Boolean.parseBoolean(value.trim());
    }

    public static <T extends Enum<T>> T getEnum(Environment environment, String key, Class<T> enumType) {
        return Enum.valueOf(enumType, getRequired(environment, key).toUpperCase(Locale.ROOT).replace('-', '_'));
    }

    public static <T extends Enum<T>> List<T> getEnumCsv(
        Environment environment,
        String pluralKey,
        String singularKey,
        Class<T> enumType
    ) {
        return getCsv(environment, pluralKey, singularKey, true).stream()
            .map(item -> Enum.valueOf(enumType, item.replace('-', '_')))
            .toList();
    }

    public static List<String> getCsv(Environment environment, String pluralKey, String singularKey) {
        return getCsv(environment, pluralKey, singularKey, false);
    }

    public static List<String> getCsv(Environment environment, String pluralKey, String singularKey, boolean uppercase) {
        return getCsv(environment, pluralKey, singularKey, uppercase, null);
    }

    public static List<String> getOptionalCsv(
        Environment environment,
        String pluralKey,
        String singularKey,
        boolean uppercase
    ) {
        String value = get(environment, pluralKey);
        if (value == null || value.isBlank()) {
            value = get(environment, singularKey);
        }
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return splitCsv(value, uppercase);
    }

    public static List<MarketType> getOptionalMarketTypes(Environment environment) {
        return getOptionalCsv(environment, "market-types", "market-type", true).stream()
            .map(BinanceJobProperties::marketType)
            .toList();
    }

    public static List<String> getOptionalSymbolFilter(Environment environment) {
        List<String> symbols = getOptionalCsv(environment, "symbols", "symbol", true);
        if (symbols.size() == 1 && ALL_SYMBOLS.equals(symbols.get(0))) {
            return List.of();
        }
        validateExclusiveToken(symbols, ALL_SYMBOLS, "symbols=ALL cannot be combined with explicit symbols.");
        return symbols;
    }

    public static List<String> getOptionalIntervals(Environment environment) {
        List<String> intervals = getOptionalCsv(environment, "intervals", "interval", false);
        if (intervals.size() == 1 && TARGET_INTERVALS_TOKEN.equalsIgnoreCase(intervals.get(0))) {
            return List.of(TARGET_INTERVALS_TOKEN);
        }
        validateExclusiveToken(
            intervals,
            TARGET_INTERVALS_TOKEN,
            "intervals=TARGET cannot be combined with explicit intervals."
        );
        return intervals;
    }

    public static void validateExclusiveToken(List<String> values, String token, String message) {
        if (values.stream().anyMatch(value -> token.equalsIgnoreCase(value)) && values.size() > 1) {
            throw new IllegalArgumentException(message);
        }
    }

    public static List<String> getCsv(
        Environment environment,
        String pluralKey,
        String singularKey,
        boolean uppercase,
        List<String> defaultValue
    ) {
        String value = get(environment, pluralKey);
        if (value == null || value.isBlank()) {
            value = get(environment, singularKey);
        }
        if (value == null || value.isBlank()) {
            if (defaultValue != null) {
                return defaultValue;
            }
            throw new IllegalArgumentException("Missing required property: " + pluralKey);
        }
        return splitCsv(value, uppercase);
    }

    private static List<String> splitCsv(String value, boolean uppercase) {
        return Arrays.stream(value.split(","))
            .map(String::trim)
            .filter(item -> !item.isBlank())
            .map(item -> uppercase ? item.toUpperCase(Locale.ROOT) : item)
            .toList();
    }

    private static MarketType marketType(String value) {
        return MarketType.valueOf(value.replace('-', '_'));
    }
}
