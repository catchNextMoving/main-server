package wcwdfu.weasel.batch.binance.infra.lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class PostgresSessionAdvisoryLockManagerTest {

    private static final String LOCK_NAME = "test:lock";

    @Test
    void acquiredSessionLockIsReleasedBeforeReturningTheConnection() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement tryStatement = mock(PreparedStatement.class);
        PreparedStatement unlockStatement = mock(PreparedStatement.class);
        ResultSet tryResult = mock(ResultSet.class);
        ResultSet unlockResult = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(tryStatement, unlockStatement);
        when(tryStatement.executeQuery()).thenReturn(tryResult);
        when(tryResult.next()).thenReturn(true);
        when(tryResult.getBoolean(1)).thenReturn(true);
        when(unlockStatement.executeQuery()).thenReturn(unlockResult);
        when(unlockResult.next()).thenReturn(true);
        when(unlockResult.getBoolean(1)).thenReturn(true);

        var handle = new PostgresSessionAdvisoryLockManager(dataSource).tryAcquire(LOCK_NAME);
        assertThat(handle).isPresent();
        handle.orElseThrow().close();

        verify(tryStatement).setString(1, LOCK_NAME);
        verify(unlockStatement).setString(1, LOCK_NAME);
        verify(connection, never()).abort(org.mockito.ArgumentMatchers.any());
        verify(connection).close();
    }

    @Test
    void unavailableSessionLockClosesTheConnectionAndReturnsEmpty() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement tryStatement = mock(PreparedStatement.class);
        ResultSet tryResult = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(tryStatement);
        when(tryStatement.executeQuery()).thenReturn(tryResult);
        when(tryResult.next()).thenReturn(true);
        when(tryResult.getBoolean(1)).thenReturn(false);

        var handle = new PostgresSessionAdvisoryLockManager(dataSource).tryAcquire(LOCK_NAME);

        assertThat(handle).isEmpty();
        verify(connection).close();
    }

    @Test
    void failedUnlockDiscardsThePooledSessionSoTheLockCannotLeak() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement tryStatement = mock(PreparedStatement.class);
        PreparedStatement unlockStatement = mock(PreparedStatement.class);
        ResultSet tryResult = mock(ResultSet.class);
        ResultSet unlockResult = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(tryStatement, unlockStatement);
        when(tryStatement.executeQuery()).thenReturn(tryResult);
        when(tryResult.next()).thenReturn(true);
        when(tryResult.getBoolean(1)).thenReturn(true);
        when(unlockStatement.executeQuery()).thenReturn(unlockResult);

        var handle = new PostgresSessionAdvisoryLockManager(dataSource).tryAcquire(LOCK_NAME);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handle.orElseThrow().close())
            .isInstanceOf(IllegalStateException.class);
        verify(connection).abort(org.mockito.ArgumentMatchers.any());
        verify(connection).close();
    }
}
