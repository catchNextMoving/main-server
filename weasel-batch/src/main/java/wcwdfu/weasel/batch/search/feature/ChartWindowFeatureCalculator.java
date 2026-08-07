package wcwdfu.weasel.batch.search.feature;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import org.springframework.stereotype.Component;

@Component
class ChartWindowFeatureCalculator {

    ChartWindowFeatureRow calculate(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int windowSize,
        String featureVersion,
        List<ChartWindowFeatureCandle> candles
    ) {
        if (candles.size() != windowSize) {
            throw new IllegalArgumentException("candle count must match window size.");
        }

        ChartWindowFeatureData data = calculateData(candles);

        return new ChartWindowFeatureRow(
            symbol.id(),
            symbol.exchange(),
            symbol.marketType(),
            symbol.symbol(),
            interval,
            windowSize,
            data.windowStartTime(),
            data.windowEndTime(),
            featureVersion,
            vectorLiteral(data.points()),
            data.priceChangePct(),
            data.volatility(),
            data.avgQuoteVolume(),
            data.maxQuoteVolume(),
            data.totalQuoteVolume(),
            data.volumeSpikeRatio(),
            data.volumeTrendSlope()
        );
    }

    ChartWindowFeatureData calculateData(List<ChartWindowFeatureCandle> candles) {
        if (candles.isEmpty()) {
            throw new IllegalArgumentException("candles must not be empty.");
        }
        List<Double> logCloses = logCloses(candles);
        List<ChartWindowFeaturePoint> points = featurePoints(candles, logCloses);
        ChartWindowFeatureCandle first = candles.get(0);
        ChartWindowFeatureCandle last = candles.get(candles.size() - 1);
        BigDecimal firstClose = positive(first.closePrice());
        BigDecimal lastClose = positive(last.closePrice());
        double priceChangePct = lastClose.subtract(firstClose)
            .divide(firstClose, MathContext.DECIMAL64)
            .doubleValue();
        return new ChartWindowFeatureData(
            points,
            first.openTime(),
            last.closeTime(),
            finite(priceChangePct),
            volatility(logCloses),
            avgQuoteVolume(candles),
            maxQuoteVolume(candles),
            totalQuoteVolume(candles),
            volumeSpikeRatio(candles),
            volumeTrendSlope(candles)
        );
    }

    List<ChartWindowFeaturePoint> featurePoints(List<ChartWindowFeatureCandle> candles) {
        return calculateData(candles).points();
    }

    private List<ChartWindowFeaturePoint> featurePoints(
        List<ChartWindowFeatureCandle> candles,
        List<Double> logCloses
    ) {
        double minLogClose = logCloses.stream().mapToDouble(Double::doubleValue).min().orElse(0.0);
        double maxLogClose = logCloses.stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
        double logCloseRange = maxLogClose - minLogClose;

        List<ChartWindowFeaturePoint> points = new ArrayList<>(candles.size());
        for (int i = 0; i < candles.size(); i++) {
            double priceLevel = logCloseRange == 0.0 ? 0.5 : (logCloses.get(i) - minLogClose) / logCloseRange;
            CandleShape shape = candleShape(candles.get(i));
            points.add(new ChartWindowFeaturePoint(
                finite(priceLevel),
                finite(shape.signedBodyRatio()),
                finite(shape.upperWickRatio()),
                finite(shape.lowerWickRatio())
            ));
        }
        return List.copyOf(points);
    }

    String vectorLiteral(List<ChartWindowFeaturePoint> points) {
        List<Double> values = new ArrayList<>(points.size() * 4);
        for (ChartWindowFeaturePoint point : points) {
            values.add(point.priceLevel());
            values.add(point.signedBodyRatio());
            values.add(point.upperWickRatio());
            values.add(point.lowerWickRatio());
        }
        return vectorLiteralValues(values);
    }

    private List<Double> logCloses(List<ChartWindowFeatureCandle> candles) {
        return candles.stream()
            .map(candle -> Math.log(toPositiveDouble(candle.closePrice())))
            .toList();
    }

    private CandleShape candleShape(ChartWindowFeatureCandle candle) {
        double open = candle.openPrice().doubleValue();
        double high = candle.highPrice().doubleValue();
        double low = candle.lowPrice().doubleValue();
        double close = candle.closePrice().doubleValue();
        double range = high - low;
        if (range <= 0.0) {
            return new CandleShape(0.0, 0.0, 0.0);
        }
        double signedBodyRatio = (close - open) / range;
        double upperWickRatio = (high - Math.max(open, close)) / range;
        double lowerWickRatio = (Math.min(open, close) - low) / range;
        return new CandleShape(
            finite(signedBodyRatio),
            finite(upperWickRatio),
            finite(lowerWickRatio)
        );
    }

    private double volatility(List<Double> logCloses) {
        if (logCloses.size() < 2) {
            return 0.0;
        }
        List<Double> returns = new ArrayList<>(logCloses.size() - 1);
        for (int i = 1; i < logCloses.size(); i++) {
            returns.add(logCloses.get(i) - logCloses.get(i - 1));
        }
        double mean = returns.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double variance = returns.stream()
            .mapToDouble(value -> {
                double delta = value - mean;
                return delta * delta;
            })
            .average()
            .orElse(0.0);
        return finite(Math.sqrt(variance));
    }

    private BigDecimal avgQuoteVolume(List<ChartWindowFeatureCandle> candles) {
        return totalQuoteVolume(candles).divide(BigDecimal.valueOf(candles.size()), MathContext.DECIMAL64);
    }

    private BigDecimal maxQuoteVolume(List<ChartWindowFeatureCandle> candles) {
        return candles.stream()
            .map(this::quoteVolume)
            .max(BigDecimal::compareTo)
            .orElse(BigDecimal.ZERO);
    }

    private BigDecimal totalQuoteVolume(List<ChartWindowFeatureCandle> candles) {
        BigDecimal total = BigDecimal.ZERO;
        for (ChartWindowFeatureCandle candle : candles) {
            total = total.add(quoteVolume(candle));
        }
        return total;
    }

    private double volumeSpikeRatio(List<ChartWindowFeatureCandle> candles) {
        double avg = avgQuoteVolume(candles).doubleValue();
        if (avg <= 0.0) {
            return 0.0;
        }
        return finite(maxQuoteVolume(candles).doubleValue() / avg);
    }

    private double volumeTrendSlope(List<ChartWindowFeatureCandle> candles) {
        if (candles.size() < 2) {
            return 0.0;
        }
        double avg = avgQuoteVolume(candles).doubleValue();
        if (avg <= 0.0) {
            return 0.0;
        }
        double xMean = (candles.size() - 1) / 2.0;
        double yMean = candles.stream()
            .mapToDouble(candle -> quoteVolume(candle).doubleValue() / avg)
            .average()
            .orElse(0.0);
        double numerator = 0.0;
        double denominator = 0.0;
        for (int i = 0; i < candles.size(); i++) {
            double xDelta = i - xMean;
            double yDelta = quoteVolume(candles.get(i)).doubleValue() / avg - yMean;
            numerator += xDelta * yDelta;
            denominator += xDelta * xDelta;
        }
        if (denominator == 0.0) {
            return 0.0;
        }
        return finite(numerator / denominator);
    }

    private BigDecimal quoteVolume(ChartWindowFeatureCandle candle) {
        return candle.quoteAssetVolume() == null ? BigDecimal.ZERO : candle.quoteAssetVolume();
    }

    private String vectorLiteralValues(List<Double> values) {
        StringJoiner joiner = new StringJoiner(",", "[", "]");
        for (double value : values) {
            joiner.add(Double.toString(finite(value)));
        }
        return joiner.toString();
    }

    private double toPositiveDouble(BigDecimal value) {
        return positive(value).doubleValue();
    }

    private BigDecimal positive(BigDecimal value) {
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("price must be positive.");
        }
        return value;
    }

    private double finite(double value) {
        if (Double.isFinite(value)) {
            return value;
        }
        return 0.0;
    }

    private record CandleShape(
        double signedBodyRatio,
        double upperWickRatio,
        double lowerWickRatio
    ) {
    }
}
