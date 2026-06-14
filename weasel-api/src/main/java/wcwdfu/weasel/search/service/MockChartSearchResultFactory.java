package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.search.domain.ChartSearchRequest;

@Component
class MockChartSearchResultFactory {

    private static final int CHART_PREVIEW_LIMIT = 4;

    Map<String, Object> create(ChartSearchRequest request) {
        List<Map<String, Object>> results = new ArrayList<>();
        int startRank = request.getResultOffset() + 1;
        for (int index = 0; index < request.getResultLimit(); index++) {
            results.add(mockResult(startRank + index, index));
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("topScore", results.isEmpty() ? null : results.get(0).get("similarityScore"));
        summary.put("searchedTimeframes", List.of("1h", "4h"));
        summary.put("searchedMarketScope", "FUTURES_ONLY");
        summary.put("mock", true);

        Map<String, Object> resultSet = new LinkedHashMap<>();
        resultSet.put("resultCount", results.size());
        resultSet.put("chartPreviewLimit", CHART_PREVIEW_LIMIT);
        resultSet.put("results", results);
        resultSet.put("summary", summary);
        return resultSet;
    }

    private Map<String, Object> mockResult(int rank, int index) {
        long highlightStart = Instant.parse("2025-10-09T00:00:00Z").getEpochSecond() + index * 86_400L;
        long highlightEnd = highlightStart + 80L * 3_600L;
        long chartStart = highlightStart - 12L * 3_600L;
        long chartEnd = highlightEnd + 12L * 3_600L;

        Map<String, Object> market = new LinkedHashMap<>();
        market.put("listingId", "binance-perp-btcusdt");
        market.put("exchange", "BINANCE");
        market.put("marketType", "USD_M_FUTURES");
        market.put("market", "futures");
        market.put("symbol", "BTCUSDT");
        market.put("displayName", "BTC/USDT Perp");
        market.put("timeframe", index % 2 == 0 ? "1h" : "4h");

        Map<String, Object> window = new LinkedHashMap<>();
        window.put("startTime", highlightStart);
        window.put("endTime", highlightEnd);
        window.put("windowBars", 80);

        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("afterReturn1", round(-0.0123 + index * 0.0007));
        outcome.put("afterReturn3", round(-0.0312 + index * 0.0011));
        outcome.put("afterReturn7", round(0.0441 - index * 0.0008));
        outcome.put("maxRunup", round(0.0812 - index * 0.0006));
        outcome.put("maxDrawdown", round(-0.0521 + index * 0.0005));

        Map<String, Object> chartTarget = new LinkedHashMap<>();
        chartTarget.put("listingId", market.get("listingId"));
        chartTarget.put("timeframe", market.get("timeframe"));
        chartTarget.put("startTime", chartStart);
        chartTarget.put("endTime", chartEnd);
        chartTarget.put("highlightStartTime", highlightStart);
        chartTarget.put("highlightEndTime", highlightEnd);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rank", rank);
        result.put("similarityScore", round(0.9123 - index * 0.006));
        result.put("distance", round(0.0877 + index * 0.006));
        result.put("market", market);
        result.put("window", window);
        result.put("outcome", outcome);
        result.put("chartTarget", chartTarget);
        result.put("previewFeature", null);
        return result;
    }

    private double round(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }
}
