package wcwdfu.weasel.batch.binance.infra.lock

import wcwdfu.weasel.common.text.isNullOrJavaBlank

import java.util.Optional

import org.springframework.stereotype.Component
import java.sql.Connection
import java.sql.SQLException
import java.util.*
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import javax.sql.DataSource

@Component
class PostgresSessionAdvisoryLockManager(
    private val dataSource: DataSource
) {

    fun tryAcquire(lockName: String?): Optional<LockHandle> {
        require(!lockName.isNullOrJavaBlank()) { "Advisory lock name must not be blank." }
        var connection: Connection? = null
        try {
            connection = dataSource.getConnection()
            connection.prepareStatement(TRY_LOCK_SQL).use { statement ->
                statement.setString(1, lockName)
                statement.executeQuery().use { resultSet ->
                    if (!resultSet.next() || !resultSet.getBoolean(1)) {
                        connection.close()
                        return Optional.empty<LockHandle>()
                    }
                }
            }
            return Optional.of<LockHandle>(LockHandle(connection, lockName))
        } catch (exception: SQLException) {
            discardQuietly(connection, exception)
            throw IllegalStateException("Failed to acquire the database advisory lock: " + lockName, exception)
        }
    }

    class LockHandle(private val connection: Connection, private val lockName: String) : AutoCloseable {
        private val closed = AtomicBoolean()

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            var failure: SQLException? = null
            try {
                connection.prepareStatement(UNLOCK_SQL).use { statement ->
                    statement.setString(1, lockName)
                    statement.executeQuery().use { resultSet ->
                        if (!resultSet.next() || !resultSet.getBoolean(1)) {
                            throw SQLException("The advisory lock was not owned by this session: " + lockName)
                        }
                    }
                }
            } catch (exception: SQLException) {
                failure = exception
            } finally {
                if (failure != null) discardQuietly(connection, failure)
                try { connection.close() } catch (closeFailure: SQLException) {
                    if (failure == null) failure = closeFailure else {
                        failure.addSuppressed(closeFailure)
                    }
                }
            }
            if (failure != null) {
                throw IllegalStateException("Failed to release the database advisory lock: " + lockName, failure)
            }
        }
    }

    companion object {
        private const val TRY_LOCK_SQL = "select pg_try_advisory_lock(hashtext(current_database()), hashtext(?))"
        private const val UNLOCK_SQL = "select pg_advisory_unlock(hashtext(current_database()), hashtext(?))"

        private fun discardQuietly(connection: Connection?, failure: SQLException) {
            if (connection == null) return
            try {
                connection.abort(Executor { obj: Runnable -> obj.run() })
            } catch (abortFailure: SQLException) {
                failure.addSuppressed(abortFailure)
            }
        }
    }
}
