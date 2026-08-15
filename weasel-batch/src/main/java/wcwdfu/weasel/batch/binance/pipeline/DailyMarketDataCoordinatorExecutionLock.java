package wcwdfu.weasel.batch.binance.pipeline;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

@Component
public class DailyMarketDataCoordinatorExecutionLock {

    private static final String LOCK_NAME = "weasel:binance:daily-market-data-coordinator";
    private static final String TRY_LOCK_SQL =
        "select pg_try_advisory_lock(hashtext(current_database()), hashtext(?))";
    private static final String UNLOCK_SQL =
        "select pg_advisory_unlock(hashtext(current_database()), hashtext(?))";

    private final DataSource dataSource;

    public DailyMarketDataCoordinatorExecutionLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public Optional<LockHandle> tryAcquire() {
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(TRY_LOCK_SQL)) {
                statement.setString(1, LOCK_NAME);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next() || !resultSet.getBoolean(1)) {
                        connection.close();
                        return Optional.empty();
                    }
                }
            }
            return Optional.of(new LockHandle(connection));
        } catch (SQLException exception) {
            discardQuietly(connection, exception);
            throw new IllegalStateException("Failed to acquire the daily coordinator database lock.", exception);
        }
    }

    public static final class LockHandle implements AutoCloseable {

        private final Connection connection;
        private final AtomicBoolean closed = new AtomicBoolean();

        private LockHandle(Connection connection) {
            this.connection = connection;
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            SQLException failure = null;
            try (PreparedStatement statement = connection.prepareStatement(UNLOCK_SQL)) {
                statement.setString(1, LOCK_NAME);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next() || !resultSet.getBoolean(1)) {
                        throw new SQLException("The daily coordinator advisory lock was not owned by this session.");
                    }
                }
            } catch (SQLException exception) {
                failure = exception;
            } finally {
                if (failure != null) {
                    discardQuietly(connection, failure);
                }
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
                throw new IllegalStateException("Failed to release the daily coordinator database lock.", failure);
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Closing the failed acquisition connection is best effort.
        }
    }

    private static void discardQuietly(Connection connection, SQLException failure) {
        if (connection == null) {
            return;
        }
        try {
            connection.abort(Runnable::run);
        } catch (SQLException abortFailure) {
            failure.addSuppressed(abortFailure);
        }
    }
}
