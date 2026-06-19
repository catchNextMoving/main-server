package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SearchEngineSearchResponseTest {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .findAndAddModules()
        .build();

    @Test
    void deserializesMultiScaleResponseIntoTypedRecords() throws Exception {
        String json = """
            {
              "status": "ok",
              "requestId": "100",
              "searchProfile": "multi_scale",
              "querySource": "db_ohlcv",
              "query": {
                "symbol": "BTCUSDT",
                "interval": "1h",
                "rangeStart": "2026-01-01T00:00:00Z",
                "rangeEnd": "2026-01-02T16:00:00Z",
                "detectedCandleCount": 40,
                "searchProfile": "multi_scale",
                "queryRawWindowSize": 40,
                "embeddingResolution": 48,
                "distanceMetric": "l2",
                "featureVersion": "embedding_v1"
              },
              "searchOptions": {
                "searchProfile": "multi_scale",
                "interval": "1h",
                "queryRawWindowSize": 40,
                "embeddingResolution": 48,
                "candidateRawWindowSizes": [48, 96, 192, 384],
                "distanceMetric": "l2",
                "topK": 1500,
                "filters": {
                  "minMaxQuoteVolume": 10000000000
                },
                "rerankWeights": {
                  "priceShape": 0.3,
                  "candleShape": 0.25,
                  "wick": 0.15,
                  "volatility": 0.0,
                  "volumePattern": 0.05,
                  "relativeTurningPoint": 0.15,
                  "timeScalePenalty": 0.1
                }
              },
              "warnings": [],
              "missingFields": [],
              "results": [
                {
                  "rank": 1,
                  "symbol": "ETHUSDT",
                  "interval": "1h",
                  "startTime": "2024-03-01T00:00:00Z",
                  "endTime": "2024-03-09T00:00:00Z",
                  "window": {
                    "searchProfile": "multi_scale",
                    "rawWindowSize": 192,
                    "embeddingResolution": 48,
                    "timeScaleRatio": 4.8
                  },
                  "distance": 0.184,
                  "score": 0.87,
                  "scores": {
                    "total": 0.87,
                    "priceShape": 0.91,
                    "candleShape": 0.84,
                    "wick": 0.78,
                    "volatility": 0.66,
                    "volumePattern": 0.52,
                    "relativeTurningPoint": 0.88,
                    "timeScalePenalty": 0.12
                  },
                  "metadata": {
                    "marketType": "crypto",
                    "priceChangePct": 12.4,
                    "volatility": 0.038,
                    "avgQuoteVolume": 18000000000,
                    "maxQuoteVolume": 44000000000,
                    "totalQuoteVolume": 3450000000000,
                    "volumeSpikeRatio": 2.7,
                    "volumeTrendSlope": 0.18,
                    "featureVersion": "embedding_v1"
                  },
                  "chartDataRef": "ohlcv:ETHUSDT:1h:2024-03-01T00:00:00Z:2024-03-09T00:00:00Z",
                  "explanation": "Similar after time-scale normalization."
                }
              ]
            }
            """;

        SearchEngineSearchResponse response = OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse.class);

        assertThat(response.searchProfile()).isEqualTo("multi_scale");
        assertThat(response.query().queryRawWindowSize()).isEqualTo(40);
        assertThat(response.searchOptions().filters().minMaxQuoteVolume())
            .isEqualByComparingTo(new BigDecimal("10000000000"));
        assertThat(response.results()).hasSize(1);
        SearchEngineSearchResponse.Result result = response.results().get(0);
        assertThat(result.startTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"));
        assertThat(result.window().searchProfile()).isEqualTo("multi_scale");
        assertThat(result.window().rawWindowSize()).isEqualTo(192);
        assertThat(result.scores().total()).isEqualTo(0.87);
        assertThat(result.metadata().featureVersion()).isEqualTo("embedding_v1");
    }
}
