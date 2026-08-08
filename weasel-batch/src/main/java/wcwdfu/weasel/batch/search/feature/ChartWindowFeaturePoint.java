package wcwdfu.weasel.batch.search.feature;

record ChartWindowFeaturePoint(
    double priceLevel,
    double signedBodyRatio,
    double upperWickRatio,
    double lowerWickRatio
) {

    static ChartWindowFeaturePoint interpolate(
        ChartWindowFeaturePoint left,
        ChartWindowFeaturePoint right,
        double fraction
    ) {
        return new ChartWindowFeaturePoint(
            interpolate(left.priceLevel(), right.priceLevel(), fraction),
            interpolate(left.signedBodyRatio(), right.signedBodyRatio(), fraction),
            interpolate(left.upperWickRatio(), right.upperWickRatio(), fraction),
            interpolate(left.lowerWickRatio(), right.lowerWickRatio(), fraction)
        );
    }

    double squaredDistance(ChartWindowFeaturePoint other) {
        return square(priceLevel - other.priceLevel)
            + square(signedBodyRatio - other.signedBodyRatio)
            + square(upperWickRatio - other.upperWickRatio)
            + square(lowerWickRatio - other.lowerWickRatio);
    }

    private static double interpolate(double left, double right, double fraction) {
        return left + (right - left) * fraction;
    }

    private static double square(double value) {
        return value * value;
    }
}
