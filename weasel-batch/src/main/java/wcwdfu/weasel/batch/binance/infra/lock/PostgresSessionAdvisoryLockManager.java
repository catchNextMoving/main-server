package wcwdfu.weasel.batch.binance.infra.lock;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PostgresSessionAdvisoryLockManager {

    private static final String TRY_LOCK_SQL =
        "select pg_try_advisory_lock(hashtext(current_database()), hashtext(?))";
    private static final String UNLOCK_SQL =
        "select pg_advisory_unlock(hashtext(current_database()), hashtext(?))";

    private final DataSource dataSource;

    public Optional<LockHandle> tryAcquire(String lockName) {
        if (lockName == null || lockName.isBlank()) {
            throw new IllegalArgumentException("Advisory lock name must not be blank.");
        }
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(TRY_LOCK_SQL)) {
                statement.setString(1, lockName);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next() || !resultSet.getBoolean(1)) {
                        connection.close();
                        return Optional.empty();
                    }
                }
            }
            return Optional.of(new LockHandle(connection, lockName));
        } catch (SQLException exception) {
            discardQuietly(connection, exception);
            throw new IllegalStateException("Failed to acquire the database advisory lock: " + lockName, exception);
        }
    }

    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class LockHandle implements AutoCloseable {

        private final Connection connection;
        private final String lockName;
        private final AtomicBoolean closed = new AtomicBoolean();

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            SQLException failure = null;
            try (PreparedStatement statement = connection.prepareStatement(UNLOCK_SQL)) {
                statement.setString(1, lockName);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next() || !resultSet.getBoolean(1)) {
                        throw new SQLException("The advisory lock was not owned by this session: " + lockName);
                    }
                }
            } catch (SQLException exception) {
                failure = exception;
            } finally {
                if (failure != null) discardQuietly(connection, failure);
                try {
                    connection.close();
                } catch (SQLException closeFailure) {
                    if (failure == null) {
                        failure = closeFailure;
                    } else {
                        failure.addSuppressed(closeFailure);
                    }
                }
            }
            if (failure != null) {
                throw new IllegalStateException("Failed to release the database advisory lock: " + lockName, failure);
            }
        }
    }

    private static void discardQuietly(Connection connection, SQLException failure) {
        if (connection == null) return;
        try {
            connection.abort(Runnable::run);
        } catch (SQLException abortFailure) {
            failure.addSuppressed(abortFailure);
        }
    }
}
