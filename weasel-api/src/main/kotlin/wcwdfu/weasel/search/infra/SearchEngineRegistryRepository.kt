package wcwdfu.weasel.search.infra

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.SQLException

@Repository
class SearchEngineRegistryRepository(private val jdbcTemplate: JdbcTemplate) {
    fun defaultEngineId(): String? {
        return jdbcTemplate.queryForObject<String>(
            """select engine_id
from search_engine_definition
where enabled = true and default_engine = true
order by engine_id
limit 1""", String::class.java
        )
    }

    fun findEnabled(engineId: String?): EngineDefinition? {
        return jdbcTemplate.query<EngineDefinition>(
            """select e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count,
       count(a.artifact_key) filter (where a.status = 'ACTIVE') as active_artifact_count
from search_engine_definition e
left join search_engine_artifact_build a on a.engine_id = e.engine_id
where e.engine_id = ? and e.enabled = true
group by e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count""", RowMapper { rs: ResultSet?, rowNum: Int -> definition(rs!!) }, engineId
        ).stream().findFirst().orElse(null)
    }

    fun findSelectable(): MutableList<EngineDefinition> {
        return jdbcTemplate.query<EngineDefinition>(
            """select e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count,
       count(a.artifact_key) filter (where a.status = 'ACTIVE') as active_artifact_count
from search_engine_definition e
left join search_engine_artifact_build a on a.engine_id = e.engine_id
where e.enabled = true
group by e.engine_id, e.display_name, e.admin_selectable, e.required_artifact_count
order by e.default_engine desc, e.engine_id""", RowMapper { rs: ResultSet?, rowNum: Int -> definition(rs!!) })
    }

    @kotlin.Throws(SQLException::class)
    private fun definition(rs: ResultSet): EngineDefinition {
        return EngineDefinition(
            rs.getString("engine_id"),
            rs.getString("display_name"),
            rs.getBoolean("admin_selectable"),
            rs.getInt("required_artifact_count"),
            rs.getInt("active_artifact_count")
        )
    }

    @kotlin.jvm.JvmRecord
    data class EngineDefinition(
        val engineId: String?,
        val displayName: String?,
        val adminSelectable: Boolean,
        val requiredArtifactCount: Int,
        val activeArtifactCount: Int
    ) {
        fun ready(): Boolean { return activeArtifactCount >= requiredArtifactCount }
    }
}
