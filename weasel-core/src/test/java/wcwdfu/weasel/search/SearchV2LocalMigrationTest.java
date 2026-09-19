package wcwdfu.weasel.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SearchV2LocalMigrationTest {

    @Test
    void migrationCreatesEmptySidecarLifecycleWithoutHeavyBackfillOrHnswBuild() throws IOException {
        String sql;
        try (var migration = getClass().getResourceAsStream(
            "/db/local-migration/V1__create_search_v2_price_sidecar.sql"
        )) {
            assertThat(migration).isNotNull();
            sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8).toLowerCase();
        }

        assertThat(sql)
            .contains("search_engine_artifact_build")
            .contains("'v2'")
            .contains("chart_window_price_feature_v2_")
            .doesNotContain("chart_search_request")
            .doesNotContain("generated always")
            .doesNotContain("using hnsw")
            .doesNotContain("insert into chart_window_price_feature_v2_");
    }
}
