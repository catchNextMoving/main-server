package wcwdfu.weasel.batch.search.feature.generation;

import java.time.Duration;
import java.util.List;
import java.util.Set;

public final class ChartWindowFeaturePolicy {

    public static final List<String> SUPPORTED_INTERVALS = List.of(
        "5m", "15m", "30m", "1h", "4h", "1d", "3d", "1w"
    );
    public static final List<Integer> SUPPORTED_WINDOW_SIZES = List.of(
        12, 24, 48, 72, 96, 120, 144, 168, 192, 216, 240
    );
    public static final List<Integer> DEFAULT_WINDOW_SIZES = List.of(
        12, 24, 48, 72, 96, 120, 144
    );

    private static final Set<String> SHORT_CRYPTO_INTERVALS = Set.of("5m", "15m", "30m");
    private static final Set<String> DAILY_OR_HIGHER_INTERVALS = Set.of("1d", "3d", "1w");
    private static final Set<String> SHORT_CRYPTO_SYMBOLS = Set.of("BTCUSDT", "ETHUSDT");
    private static final Set<String> SHORT_CRYPTO_MARKET_TYPES = Set.of("SPOT", "USD_M_FUTURES");
    private static final int MAX_STANDARD_WINDOW_SIZE = 144;

    private ChartWindowFeaturePolicy() {
    }

    public static boolean supports(String interval, int windowSize) {
        if (!SUPPORTED_INTERVALS.contains(interval) || !SUPPORTED_WINDOW_SIZES.contains(windowSize)) {
            return false;
        }
        return windowSize <= MAX_STANDARD_WINDOW_SIZE || DAILY_OR_HIGHER_INTERVALS.contains(interval);
    }

    public static boolean supportsSymbol(String interval, String marketType, String symbol) {
        if (!SHORT_CRYPTO_INTERVALS.contains(interval)) {
            return true;
        }
        return SHORT_CRYPTO_MARKET_TYPES.contains(marketType) && SHORT_CRYPTO_SYMBOLS.contains(symbol);
    }

    public static int maxWindowSize(String interval, List<Integer> requestedWindowSizes) {
        return requestedWindowSizes.stream()
            .mapToInt(Integer::intValue)
            .filter(windowSize -> supports(interval, windowSize))
            .max()
            .orElseThrow(() -> new IllegalArgumentException(
                "No supported window-size for interval: " + interval
            ));
    }

    static int stride(int windowSize) {
        return switch (windowSize) {
            case 12 -> 4;
            case 24 -> 8;
            case 48, 72, 96, 120, 144, 168, 192, 216, 240 -> 12;
            default -> throw new IllegalArgumentException("Unsupported window size: " + windowSize);
        };
    }

    static Duration intervalDuration(String interval) {
        return switch (interval) {
            case "5m" -> Duration.ofMinutes(5);
            case "15m" -> Duration.ofMinutes(15);
            case "30m" -> Duration.ofMinutes(30);
            case "1h" -> Duration.ofHours(1);
            case "4h" -> Duration.ofHours(4);
            case "1d" -> Duration.ofDays(1);
            case "3d" -> Duration.ofDays(3);
            case "1w" -> Duration.ofDays(7);
            default -> throw new IllegalArgumentException("Unsupported interval: " + interval);
        };
    }

    static String tableName(int windowSize) {
        if (!SUPPORTED_WINDOW_SIZES.contains(windowSize)) {
            throw new IllegalArgumentException("Unsupported window size: " + windowSize);
        }
        return "chart_window_feature_fixed_" + windowSize;
    }
}
