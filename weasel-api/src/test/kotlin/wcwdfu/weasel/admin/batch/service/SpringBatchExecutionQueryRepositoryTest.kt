package wcwdfu.weasel.admin.batch.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import java.sql.ResultSet

class SpringBatchExecutionQueryRepositoryTest {
    @Test
    fun preservesNullableParameterValuesFromBatchMetadata() {
        val resultSet = Mockito.mock(ResultSet::class.java)
        Mockito.`when`(resultSet.getLong("job_execution_id")).thenReturn(7L)
        Mockito.`when`(resultSet.getString("parameter_name")).thenReturn("targetMonth")
        Mockito.`when`(resultSet.getString("parameter_value")).thenReturn(null)
        val jdbcTemplate = Mockito.mock(JdbcTemplate::class.java) { invocation ->
            if (invocation.method.name == "query") {
                val mapper = invocation.getArgument<RowMapper<Any>>(1)
                mutableListOf(mapper.mapRow(resultSet, 0))
            } else Mockito.RETURNS_DEFAULTS.answer(invocation)
        }

        val parameters = SpringBatchExecutionQueryRepository(jdbcTemplate).findParameters(mutableListOf(7L))

        assertThat(parameters[7L]).containsEntry("targetMonth", null)
    }
}
