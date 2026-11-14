package wcwdfu.weasel.batch.binance.infra.lock

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager.LockHandle
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.concurrent.Executor
import javax.sql.DataSource

class PostgresSessionAdvisoryLockManagerTest {
    @Test
    fun nullLockNameFromJavaIsRejectedWithValidationMessageBeforeOpeningConnection() {
        val dataSource = Mockito.mock(DataSource::class.java)
        val manager = PostgresSessionAdvisoryLockManager(dataSource)
        val acquire = manager.javaClass.getMethod("tryAcquire", String::class.java)

        Assertions.assertThatThrownBy { acquire.invoke(manager, null) }
            .hasCauseInstanceOf(IllegalArgumentException::class.java)
            .hasRootCauseMessage("Advisory lock name must not be blank.")
        Mockito.verifyNoInteractions(dataSource)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun acquiredSessionLockIsReleasedBeforeReturningTheConnection() {
        val dataSource: DataSource = Mockito.mock<DataSource>(DataSource::class.java)
        val connection: Connection = Mockito.mock<Connection>(Connection::class.java)
        val tryStatement: PreparedStatement = Mockito.mock<PreparedStatement>(PreparedStatement::class.java)
        val unlockStatement: PreparedStatement = Mockito.mock<PreparedStatement>(PreparedStatement::class.java)
        val tryResult: ResultSet = Mockito.mock<ResultSet>(ResultSet::class.java)
        val unlockResult: ResultSet = Mockito.mock<ResultSet>(ResultSet::class.java)
        org.mockito.kotlin.whenever(dataSource.getConnection()).thenReturn(connection)
        org.mockito.kotlin.whenever(connection.prepareStatement(ArgumentMatchers.anyString()))
            .thenReturn(tryStatement, unlockStatement)
        org.mockito.kotlin.whenever(tryStatement.executeQuery()).thenReturn(tryResult)
        org.mockito.kotlin.whenever(tryResult.next()).thenReturn(true)
        org.mockito.kotlin.whenever(tryResult.getBoolean(1)).thenReturn(true)
        org.mockito.kotlin.whenever(unlockStatement.executeQuery()).thenReturn(unlockResult)
        org.mockito.kotlin.whenever(unlockResult.next()).thenReturn(true)
        org.mockito.kotlin.whenever(unlockResult.getBoolean(1)).thenReturn(true)

        val handle = PostgresSessionAdvisoryLockManager(dataSource).tryAcquire(LOCK_NAME)
        Assertions.assertThat<LockHandle?>(handle).isPresent()
        handle.orElseThrow()!!.close()

        Mockito.verify<PreparedStatement>(tryStatement).setString(1, LOCK_NAME)
        Mockito.verify<PreparedStatement>(unlockStatement).setString(1, LOCK_NAME)
        Mockito.verify<Connection>(connection, Mockito.never()).abort(org.mockito.kotlin.anyOrNull<Executor>())
        Mockito.verify<Connection>(connection).close()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun unavailableSessionLockClosesTheConnectionAndReturnsEmpty() {
        val dataSource: DataSource = Mockito.mock<DataSource>(DataSource::class.java)
        val connection: Connection = Mockito.mock<Connection>(Connection::class.java)
        val tryStatement: PreparedStatement = Mockito.mock<PreparedStatement>(PreparedStatement::class.java)
        val tryResult: ResultSet = Mockito.mock<ResultSet>(ResultSet::class.java)
        org.mockito.kotlin.whenever(dataSource.getConnection()).thenReturn(connection)
        org.mockito.kotlin.whenever(connection.prepareStatement(ArgumentMatchers.anyString()))
            .thenReturn(tryStatement)
        org.mockito.kotlin.whenever(tryStatement.executeQuery()).thenReturn(tryResult)
        org.mockito.kotlin.whenever(tryResult.next()).thenReturn(true)
        org.mockito.kotlin.whenever(tryResult.getBoolean(1)).thenReturn(false)

        val handle = PostgresSessionAdvisoryLockManager(dataSource).tryAcquire(LOCK_NAME)

        Assertions.assertThat<LockHandle?>(handle).isEmpty()
        Mockito.verify<Connection>(connection).close()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun failedUnlockDiscardsThePooledSessionSoTheLockCannotLeak() {
        val dataSource: DataSource = Mockito.mock<DataSource>(DataSource::class.java)
        val connection: Connection = Mockito.mock<Connection>(Connection::class.java)
        val tryStatement: PreparedStatement = Mockito.mock<PreparedStatement>(PreparedStatement::class.java)
        val unlockStatement: PreparedStatement = Mockito.mock<PreparedStatement>(PreparedStatement::class.java)
        val tryResult: ResultSet = Mockito.mock<ResultSet>(ResultSet::class.java)
        val unlockResult: ResultSet? = Mockito.mock<ResultSet>(ResultSet::class.java)
        org.mockito.kotlin.whenever(dataSource.getConnection()).thenReturn(connection)
        org.mockito.kotlin.whenever(connection.prepareStatement(ArgumentMatchers.anyString()))
            .thenReturn(tryStatement, unlockStatement)
        org.mockito.kotlin.whenever(tryStatement.executeQuery()).thenReturn(tryResult)
        org.mockito.kotlin.whenever(tryResult.next()).thenReturn(true)
        org.mockito.kotlin.whenever(tryResult.getBoolean(1)).thenReturn(true)
        org.mockito.kotlin.whenever(unlockStatement.executeQuery()).thenReturn(unlockResult)

        val handle = PostgresSessionAdvisoryLockManager(dataSource).tryAcquire(LOCK_NAME)

        Assertions.assertThatThrownBy(ThrowingCallable { handle.orElseThrow()!!.close() })
            .isInstanceOf(IllegalStateException::class.java)
        Mockito.verify<Connection>(connection).abort(org.mockito.kotlin.anyOrNull<Executor>())
        Mockito.verify<Connection>(connection).close()
    }

    companion object { private const val LOCK_NAME = "test:lock" }
}
