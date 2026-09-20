package wcwdfu.weasel.search.infra;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SearchEngineRegistryRepository {

    private final JdbcTemplate jdbcTemplate;

    public SearchEngineRegistryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public String defaultEngineId() {
        return jdbcTemplate.queryForObject("""
            select engine_id
            from search_engine_definition
            where enabled = true and default_engine = true
            order by engine_id
            limit 1
            """, String.class);
    }

    public EngineDefinition findEnabled(String engineId) {
        return jdbcTemplate.query("""
            select e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count,
                   count(a.artifact_key) filter (where a.status = 'ACTIVE') as active_artifact_count
            from search_engine_definition e
            left join search_engine_artifact_build a on a.engine_id = e.engine_id
            where e.engine_id = ? and e.enabled = true
            group by e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count
            """, (rs, rowNum) -> definition(rs), engineId).stream().findFirst().orElse(null);
    }

    public List<EngineDefinition> findSelectable() {
        return jdbcTemplate.query("""
            select e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count,
                   count(a.artifact_key) filter (where a.status = 'ACTIVE') as active_artifact_count
            from search_engine_definition e
            left join search_engine_artifact_build a on a.engine_id = e.engine_id
            where e.enabled = true
            group by e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count
            order by e.default_engine desc, e.engine_id
            """, (rs, rowNum) -> definition(rs));
    }

    private EngineDefinition definition(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new EngineDefinition(
            rs.getString("engine_id"),
            rs.getString("display_name"),
            rs.getBoolean("admin_selectable"),
            rs.getInt("required_artifact_count"),
            rs.getInt("active_artifact_count")
        );
    }

    public record EngineDefinition(
        String engineId,
        String displayName,
        boolean adminSelectable,
        int requiredArtifactCount,
        int activeArtifactCount
    ) {
        public boolean ready() {
            return activeArtifactCount >= requiredArtifactCount;
        }
    }
}
