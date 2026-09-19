package wcwdfu.weasel.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SearchEngineRegistryMigrationTest {

    @Test
    void migrationContainsOnlyGenericEngineLifecycleStructures() throws IOException {
        String sql;
        try (var stream = getClass().getResourceAsStream(
            "/db/migration/V40__create_search_engine_registry.sql"
        )) {
            assertThat(stream).isNotNull();
            sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(sql)
            .contains("search_engine_definition")
            .contains("search_engine_artifact_build")
            .contains("search_engine_id")
            .contains("'v1'")
            .doesNotContain("v2")
            .doesNotContain("chart_window_price_feature")
            .doesNotContain("hnsw");
    }
}
