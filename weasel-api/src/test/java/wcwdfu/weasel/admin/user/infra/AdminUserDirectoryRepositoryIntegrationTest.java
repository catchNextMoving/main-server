package wcwdfu.weasel.admin.user.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("medium")
class AdminUserDirectoryRepositoryIntegrationTest {

    @Test
    void searchesCaseInsensitivelyEscapesWildcardsAndUsesStablePages() throws Exception {
        String schema = "admin_user_directory_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.executeUpdate("""
                    insert into user_account (
                        id, google_sub, email, email_verified, nickname, name, status, role,
                        last_login_at, created_at, updated_at
                    ) values
                        (1, 'sub-1', 'first@example.com', true, 'Alpha', 'One', 'ACTIVE', 'USER', now(), now(), now()),
                        (2, 'sub-2', 'second@example.com', true, 'Beta', 'ALICE Kim', 'ACTIVE', 'USER', now(), now(), now()),
                        (3, 'sub-3', 'alice@example.com', true, 'Gamma', 'Three', 'ACTIVE', 'ADMIN', now(), now(), now()),
                        (4, 'sub-4', 'literal@example.com', true, 'percent_%_user', 'Four', 'ACTIVE', 'USER', now(), now(), now())
                    """);
            }
            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            );
            AdminUserDirectoryRepository repository = new AdminUserDirectoryRepository(
                new JdbcTemplate(dataSource)
            );

            assertThat(repository.count("ALICE")).isEqualTo(2);
            assertThat(repository.findPage("ALICE", 10, 0)).extracting(
                AdminUserDirectoryRepository.UserRecord::id
            ).containsExactly(3L, 2L);
            assertThat(repository.count("%_")).isOne();
            assertThat(repository.findPage(null, 2, 0)).extracting(
                AdminUserDirectoryRepository.UserRecord::id
            ).containsExactly(4L, 3L);
            assertThat(repository.findPage(null, 2, 2)).extracting(
                AdminUserDirectoryRepository.UserRecord::id
            ).containsExactly(2L, 1L);
            assertThat(AdminUserDirectoryRepository.UserRecord.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("id", "email", "nickname", "name", "role")
                .doesNotContain("googleSub", "contactPhoneE164", "pictureUrl");
        } finally {
            flyway.clean();
        }
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        );
    }

    private String schemaUrl(String url, String schema) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
