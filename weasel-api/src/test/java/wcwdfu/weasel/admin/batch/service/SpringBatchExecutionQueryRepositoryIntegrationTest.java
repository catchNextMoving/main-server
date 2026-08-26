package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Tag("medium")
@SpringBootTest
@Transactional
class SpringBatchExecutionQueryRepositoryIntegrationTest {

    private final SpringBatchExecutionQueryRepository repository;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    SpringBatchExecutionQueryRepositoryIntegrationTest(
        SpringBatchExecutionQueryRepository repository,
        JdbcTemplate jdbcTemplate
    ) {
        this.repository = repository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Test
    void queryReadsGenericExecutionParametersAndStepCountsFromSpringBatchMetadata() {
        long instanceId = jdbcTemplate.queryForObject("select nextval('batch_job_instance_seq')", Long.class);
        long executionId = jdbcTemplate.queryForObject("select nextval('batch_job_execution_seq')", Long.class);
        long stepId = jdbcTemplate.queryForObject("select nextval('batch_step_execution_seq')", Long.class);
        LocalDateTime startedAt = LocalDateTime.of(2026, 8, 20, 10, 0);
        jdbcTemplate.update(
            "insert into batch_job_instance (job_instance_id, version, job_name, job_key) values (?, 0, ?, ?)",
            instanceId,
            "testGenericObservationJob",
            "test-key-" + instanceId
        );
        jdbcTemplate.update(
            "insert into batch_job_execution "
                + "(job_execution_id, version, job_instance_id, create_time, start_time, end_time, status, "
                + "exit_code, exit_message, last_updated) values (?, 0, ?, ?, ?, ?, 'COMPLETED', "
                + "'COMPLETED', '', ?)",
            executionId,
            instanceId,
            startedAt,
            startedAt,
            startedAt.plusMinutes(3),
            startedAt.plusMinutes(3)
        );
        jdbcTemplate.update(
            "insert into batch_job_execution_params "
                + "(job_execution_id, parameter_name, parameter_type, parameter_value, identifying) "
                + "values (?, 'targetMonth', 'java.lang.String', '2018-01', 'Y')",
            executionId
        );
        jdbcTemplate.update(
            "insert into batch_step_execution "
                + "(step_execution_id, version, step_name, job_execution_id, create_time, start_time, end_time, "
                + "status, commit_count, read_count, filter_count, write_count, read_skip_count, write_skip_count, "
                + "process_skip_count, rollback_count, exit_code, exit_message, last_updated) "
                + "values (?, 0, 'testStep', ?, ?, ?, ?, 'COMPLETED', 1, 10, 2, 8, 0, 1, 0, 0, "
                + "'COMPLETED', '', ?)",
            stepId,
            executionId,
            startedAt,
            startedAt,
            startedAt.plusMinutes(3),
            startedAt.plusMinutes(3)
        );

        var slice = repository.findExecutions(
            startedAt.toLocalDate().atStartOfDay(),
            startedAt.toLocalDate().plusDays(1).atStartOfDay(),
            "testGenericObservationJob",
            "COMPLETED",
            0,
            20
        );

        assertThat(slice.totalElements()).isEqualTo(1);
        assertThat(slice.items()).singleElement().satisfies(item ->
            assertThat(item.executionId()).isEqualTo(executionId)
        );
        assertThat(repository.findParameters(java.util.List.of(executionId)).get(executionId))
            .containsEntry("targetMonth", "2018-01");
        assertThat(repository.findSteps(java.util.List.of(executionId)).get(executionId))
            .singleElement().satisfies(step -> {
                assertThat(step.readCount()).isEqualTo(10);
                assertThat(step.writeCount()).isEqualTo(8);
                assertThat(step.skipCount()).isEqualTo(1);
            });
    }
}
