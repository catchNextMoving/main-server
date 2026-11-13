package wcwdfu.weasel.admin.batch.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionRow
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.StepRow
import java.time.LocalDateTime

@Tag("medium")
@SpringBootTest
@Transactional
class SpringBatchExecutionQueryRepositoryIntegrationTest @Autowired constructor(
    private val repository: SpringBatchExecutionQueryRepository,
    private val jdbcTemplate: JdbcTemplate
) {
    @Test
    fun queryReadsGenericExecutionParametersAndStepCountsFromSpringBatchMetadata() {
        val instanceId: Long =
            jdbcTemplate.queryForObject<Long>("select nextval('batch_job_instance_seq')", Long::class.java)!!
        val executionId: Long =
            jdbcTemplate.queryForObject<Long>("select nextval('batch_job_execution_seq')", Long::class.java)!!
        val stepId: Long =
            jdbcTemplate.queryForObject<Long>("select nextval('batch_step_execution_seq')", Long::class.java)!!
        val startedAt = LocalDateTime.of(2026, 8, 20, 10, 0)
        jdbcTemplate.update(
            "insert into batch_job_instance (job_instance_id, version, job_name, job_key) values (?, 0, ?, ?)",
            instanceId,
            "testGenericObservationJob",
            "test-key-" + instanceId
        )
        jdbcTemplate.update(
            ("insert into batch_job_execution "
                    + "(job_execution_id, version, job_instance_id, create_time, start_time, end_time, status, "
                    + "exit_code, exit_message, last_updated) values (?, 0, ?, ?, ?, ?, 'COMPLETED', "
                    + "'COMPLETED', '', ?)"),
            executionId,
            instanceId,
            startedAt,
            startedAt,
            startedAt.plusMinutes(3),
            startedAt.plusMinutes(3)
        )
        jdbcTemplate.update(
            ("insert into batch_job_execution_params "
                    + "(job_execution_id, parameter_name, parameter_type, parameter_value, identifying) "
                    + "values (?, 'targetMonth', 'String', '2018-01', 'Y')"),
            executionId
        )
        jdbcTemplate.update(
            ("insert into batch_step_execution "
                    + "(step_execution_id, version, step_name, job_execution_id, create_time, start_time, end_time, "
                    + "status, commit_count, read_count, filter_count, write_count, read_skip_count, write_skip_count, "
                    + "process_skip_count, rollback_count, exit_code, exit_message, last_updated) "
                    + "values (?, 0, 'testStep', ?, ?, ?, ?, 'COMPLETED', 1, 10, 2, 8, 0, 1, 0, 0, "
                    + "'COMPLETED', '', ?)"),
            stepId,
            executionId,
            startedAt,
            startedAt,
            startedAt.plusMinutes(3),
            startedAt.plusMinutes(3)
        )

        val slice = repository.findExecutions(
            startedAt.toLocalDate().atStartOfDay(),
            startedAt.toLocalDate().plusDays(1).atStartOfDay(),
            "testGenericObservationJob",
            "COMPLETED",
            0,
            20
        )

        Assertions.assertThat(slice.totalElements).isEqualTo(1)
        Assertions.assertThat<ExecutionRow?>(slice.items).singleElement()
            .satisfies(ThrowingConsumer { item: ExecutionRow ->
                Assertions.assertThat(item.executionId).isEqualTo(executionId)
            }
            )
        Assertions.assertThat<String?, String?>(repository.findParameters(java.util.List.of<Long>(executionId)).get(executionId))
            .containsEntry("targetMonth", "2018-01")
        Assertions.assertThat<StepRow?>(repository.findSteps(java.util.List.of<Long>(executionId)).get(executionId))
            .singleElement().satisfies(ThrowingConsumer { step: StepRow ->
                Assertions.assertThat(step.readCount).isEqualTo(10)
                Assertions.assertThat(step.writeCount).isEqualTo(8)
                Assertions.assertThat(step.skipCount()).isEqualTo(1)
            })
    }
}
