package wcwdfu.weasel.batch.search.sidecar;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.stereotype.Service;

@Service
class SearchLocalMigrationService {

    static final String HISTORY_TABLE = "flyway_local_schema_history";

    private final DataSource dataSource;

    SearchLocalMigrationService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    int migrate() {
        return localFlyway().migrate().migrationsExecuted;
    }

    void validate() {
        localFlyway().validate();
    }

    private Flyway localFlyway() {
        return Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/local-migration")
            .table(HISTORY_TABLE)
            .baselineOnMigrate(true)
            .baselineVersion("0")
            .baselineDescription("local experiment migrations")
            .load();
    }
}
