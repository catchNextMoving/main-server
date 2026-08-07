package wcwdfu.weasel.search.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = false)
public record ChartSearchSourceChart(
    String sourceType,
    String assetClass,
    String instrumentName,
    String symbol,
    String exchange,
    String interval,
    ChartSearchSourceDateRange dateRange,
    String instrumentType,
    String productForm,
    String chartType,
    Double confidence,
    List<String> visibleTimeTicks,
    Boolean dateRangeIsInferred
) {

    public ChartSearchSourceChart {
        assetClass = normalizeAssetClass(assetClass);
    }

    public ChartSearchSourceChart(
        String sourceType,
        String assetClass,
        String instrumentName,
        String symbol,
        String exchange,
        String interval,
        ChartSearchSourceDateRange dateRange,
        String instrumentType,
        String chartType,
        Double confidence,
        List<String> visibleTimeTicks,
        Boolean dateRangeIsInferred
    ) {
        this(
            sourceType,
            assetClass,
            instrumentName,
            symbol,
            exchange,
            interval,
            dateRange,
            instrumentType,
            null,
            chartType,
            confidence,
            visibleTimeTicks,
            dateRangeIsInferred
        );
    }

    private static String normalizeAssetClass(String assetClass) {
        return assetClass != null && "stock".equalsIgnoreCase(assetClass.trim())
            ? "equity"
            : assetClass;
    }
}
