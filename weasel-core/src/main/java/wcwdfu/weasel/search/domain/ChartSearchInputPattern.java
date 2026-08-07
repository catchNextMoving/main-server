package wcwdfu.weasel.search.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = false)
public record ChartSearchInputPattern(
    String assetClass,
    String market,
    String symbol,
    String exchange,
    String timeframe,
    String instrumentType,
    String productForm,
    String dataProvider,
    Integer pointCount,
    Double extractionConfidence,
    String extractionMethod,
    List<Object> points,
    @JsonInclude(JsonInclude.Include.NON_NULL)
    ChartSearchSourceChart sourceChart
) {

    public ChartSearchInputPattern {
        assetClass = normalizeAssetClass(assetClass);
    }

    public ChartSearchInputPattern(
        String assetClass,
        String market,
        String symbol,
        String exchange,
        String timeframe,
        String instrumentType,
        String dataProvider,
        Integer pointCount,
        Double extractionConfidence,
        String extractionMethod,
        List<Object> points
    ) {
        this(
            assetClass,
            market,
            symbol,
            exchange,
            timeframe,
            instrumentType,
            null,
            dataProvider,
            pointCount,
            extractionConfidence,
            extractionMethod,
            points,
            null
        );
    }

    public ChartSearchInputPattern(
        String assetClass,
        String market,
        String symbol,
        String exchange,
        String timeframe,
        String instrumentType,
        String dataProvider,
        Integer pointCount,
        Double extractionConfidence,
        String extractionMethod,
        List<Object> points,
        ChartSearchSourceChart sourceChart
    ) {
        this(
            assetClass,
            market,
            symbol,
            exchange,
            timeframe,
            instrumentType,
            null,
            dataProvider,
            pointCount,
            extractionConfidence,
            extractionMethod,
            points,
            sourceChart
        );
    }

    private static String normalizeAssetClass(String assetClass) {
        return assetClass != null && "stock".equalsIgnoreCase(assetClass.trim())
            ? "equity"
            : assetClass;
    }
}
