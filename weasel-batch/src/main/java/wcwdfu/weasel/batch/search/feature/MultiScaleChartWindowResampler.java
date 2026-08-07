package wcwdfu.weasel.batch.search.feature;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

@Component
class MultiScaleChartWindowResampler {

    private static final double MIN_LOCAL_PROMINENCE_RATIO = 0.015;

    List<ChartWindowFeaturePoint> resample(
        List<ChartWindowFeatureCandle> candles,
        List<ChartWindowFeaturePoint> source,
        int resolution
    ) {
        if (candles.size() != source.size()) {
            throw new IllegalArgumentException("candle and feature point counts must match.");
        }
        if (source.size() < 2 || resolution < 2) {
            throw new IllegalArgumentException("source and resolution must be greater than or equal to 2.");
        }
        if (source.size() == resolution) {
            return List.copyOf(source);
        }

        List<ChartWindowFeaturePoint> result = uniformLinearResample(source, resolution);
        if (source.size() > resolution) {
            preserveAnchors(result, source, importantAnchorIndices(candles, source, resolution));
        }
        return List.copyOf(result);
    }

    private List<ChartWindowFeaturePoint> uniformLinearResample(
        List<ChartWindowFeaturePoint> source,
        int resolution
    ) {
        List<ChartWindowFeaturePoint> result = new ArrayList<>(resolution);
        double sourceLastIndex = source.size() - 1.0;
        double targetLastIndex = resolution - 1.0;
        for (int targetIndex = 0; targetIndex < resolution; targetIndex++) {
            double sourcePosition = targetIndex * sourceLastIndex / targetLastIndex;
            int leftIndex = (int) Math.floor(sourcePosition);
            int rightIndex = Math.min(leftIndex + 1, source.size() - 1);
            result.add(ChartWindowFeaturePoint.interpolate(
                source.get(leftIndex),
                source.get(rightIndex),
                sourcePosition - leftIndex
            ));
        }
        return result;
    }

    private List<Integer> importantAnchorIndices(
        List<ChartWindowFeatureCandle> candles,
        List<ChartWindowFeaturePoint> points,
        int resolution
    ) {
        int targetAnchorCount = Math.min(points.size(), Math.max(8, resolution / 3));
        Map<Integer, Double> importance = new HashMap<>();
        addAnchor(importance, 0, Double.POSITIVE_INFINITY);
        addAnchor(importance, points.size() - 1, Double.POSITIVE_INFINITY);

        double minLow = candles.stream().mapToDouble(candle -> candle.lowPrice().doubleValue()).min().orElse(0.0);
        double maxHigh = candles.stream().mapToDouble(candle -> candle.highPrice().doubleValue()).max().orElse(0.0);
        double priceRange = Math.max(maxHigh - minLow, Math.ulp(Math.max(Math.abs(maxHigh), 1.0)));

        addExtremeAnchors(candles, importance, priceRange);
        addProminentTurningPointAnchors(candles, importance, priceRange);

        TreeSet<Integer> selected = trimAnchors(importance, targetAnchorCount);
        while (selected.size() < targetAnchorCount) {
            Candidate candidate = mostPerceptuallyImportantPoint(selected, points);
            if (candidate.index() < 0) {
                break;
            }
            selected.add(candidate.index());
        }
        return List.copyOf(selected);
    }

    private void addExtremeAnchors(
        List<ChartWindowFeatureCandle> candles,
        Map<Integer, Double> importance,
        double priceRange
    ) {
        int highestHighIndex = 0;
        int lowestLowIndex = 0;
        int largestBodyIndex = 0;
        int largestUpperWickIndex = 0;
        int largestLowerWickIndex = 0;
        int largestReturnIndex = 1;
        double largestBody = -1.0;
        double largestUpperWick = -1.0;
        double largestLowerWick = -1.0;
        double largestReturn = -1.0;

        for (int i = 0; i < candles.size(); i++) {
            ChartWindowFeatureCandle candle = candles.get(i);
            if (candle.highPrice().compareTo(candles.get(highestHighIndex).highPrice()) > 0) {
                highestHighIndex = i;
            }
            if (candle.lowPrice().compareTo(candles.get(lowestLowIndex).lowPrice()) < 0) {
                lowestLowIndex = i;
            }
            double open = candle.openPrice().doubleValue();
            double close = candle.closePrice().doubleValue();
            double body = Math.abs(close - open) / priceRange;
            double upperWick = (candle.highPrice().doubleValue() - Math.max(open, close)) / priceRange;
            double lowerWick = (Math.min(open, close) - candle.lowPrice().doubleValue()) / priceRange;
            if (body > largestBody) {
                largestBody = body;
                largestBodyIndex = i;
            }
            if (upperWick > largestUpperWick) {
                largestUpperWick = upperWick;
                largestUpperWickIndex = i;
            }
            if (lowerWick > largestLowerWick) {
                largestLowerWick = lowerWick;
                largestLowerWickIndex = i;
            }
            if (i > 0) {
                double previousClose = candles.get(i - 1).closePrice().doubleValue();
                double absoluteReturn = Math.abs(Math.log(close / previousClose));
                if (absoluteReturn > largestReturn) {
                    largestReturn = absoluteReturn;
                    largestReturnIndex = i;
                }
            }
        }

        addAnchor(importance, highestHighIndex, Double.POSITIVE_INFINITY);
        addAnchor(importance, lowestLowIndex, Double.POSITIVE_INFINITY);
        addAnchor(importance, largestBodyIndex, largestBody);
        addAnchor(importance, largestUpperWickIndex, largestUpperWick);
        addAnchor(importance, largestLowerWickIndex, largestLowerWick);
        addAnchor(importance, largestReturnIndex, largestReturn);
        addAnchor(importance, largestReturnIndex - 1, largestReturn);
    }

    private void addProminentTurningPointAnchors(
        List<ChartWindowFeatureCandle> candles,
        Map<Integer, Double> importance,
        double priceRange
    ) {
        int radius = Math.max(2, candles.size() / 24);
        for (int index = 1; index < candles.size() - 1; index++) {
            int leftStart = Math.max(0, index - radius);
            int rightEnd = Math.min(candles.size() - 1, index + radius);
            double close = candles.get(index).closePrice().doubleValue();
            double leftMin = close;
            double rightMin = close;
            double leftMax = close;
            double rightMax = close;
            boolean localMaximum = true;
            boolean localMinimum = true;

            for (int left = leftStart; left < index; left++) {
                double value = candles.get(left).closePrice().doubleValue();
                leftMin = Math.min(leftMin, value);
                leftMax = Math.max(leftMax, value);
                localMaximum &= close >= value;
                localMinimum &= close <= value;
            }
            for (int right = index + 1; right <= rightEnd; right++) {
                double value = candles.get(right).closePrice().doubleValue();
                rightMin = Math.min(rightMin, value);
                rightMax = Math.max(rightMax, value);
                localMaximum &= close >= value;
                localMinimum &= close <= value;
            }

            double prominence = 0.0;
            if (localMaximum) {
                prominence = (close - Math.max(leftMin, rightMin)) / priceRange;
            } else if (localMinimum) {
                prominence = (Math.min(leftMax, rightMax) - close) / priceRange;
            }
            if (prominence >= MIN_LOCAL_PROMINENCE_RATIO) {
                addAnchor(importance, index, prominence);
            }
        }
    }

    private TreeSet<Integer> trimAnchors(Map<Integer, Double> importance, int targetAnchorCount) {
        return importance.entrySet().stream()
            .sorted(Map.Entry.<Integer, Double>comparingByValue(Comparator.reverseOrder())
                .thenComparingInt(Map.Entry::getKey))
            .limit(targetAnchorCount)
            .map(Map.Entry::getKey)
            .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
    }

    private Candidate mostPerceptuallyImportantPoint(
        TreeSet<Integer> selected,
        List<ChartWindowFeaturePoint> points
    ) {
        Candidate best = new Candidate(-1, -1.0);
        Integer left = null;
        for (int right : selected) {
            if (left != null && right - left > 1) {
                for (int index = left + 1; index < right; index++) {
                    double fraction = (index - left) / (double) (right - left);
                    ChartWindowFeaturePoint expected = ChartWindowFeaturePoint.interpolate(
                        points.get(left),
                        points.get(right),
                        fraction
                    );
                    double geometricError = points.get(index).squaredDistance(expected);
                    double coverageTieBreaker = Math.min(index - left, right - index) * 1.0e-12;
                    double score = geometricError + coverageTieBreaker;
                    if (score > best.score()) {
                        best = new Candidate(index, score);
                    }
                }
            }
            left = right;
        }
        return best;
    }

    private void preserveAnchors(
        List<ChartWindowFeaturePoint> target,
        List<ChartWindowFeaturePoint> source,
        List<Integer> anchors
    ) {
        int previousTargetIndex = -1;
        for (int anchorPosition = 0; anchorPosition < anchors.size(); anchorPosition++) {
            int sourceIndex = anchors.get(anchorPosition);
            int remainingAnchors = anchors.size() - anchorPosition - 1;
            int idealTargetIndex = (int) Math.round(
                sourceIndex * (target.size() - 1.0) / (source.size() - 1.0)
            );
            int targetIndex = Math.max(previousTargetIndex + 1, idealTargetIndex);
            targetIndex = Math.min(targetIndex, target.size() - remainingAnchors - 1);
            target.set(targetIndex, source.get(sourceIndex));
            previousTargetIndex = targetIndex;
        }
    }

    private void addAnchor(Map<Integer, Double> importance, int index, double score) {
        if (index >= 0) {
            importance.merge(index, score, Math::max);
        }
    }

    private record Candidate(int index, double score) {
    }
}
