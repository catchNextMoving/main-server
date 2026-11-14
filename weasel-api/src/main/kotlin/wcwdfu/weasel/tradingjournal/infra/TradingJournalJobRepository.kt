package wcwdfu.weasel.tradingjournal.infra

import java.util.Optional
import java.util.UUID

import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.Supplier

@Repository
class TradingJournalJobRepository(
    jdbc: JdbcTemplate, transactionManager: PlatformTransactionManager,
    @Value("\${app.trading-journal.execution-lease:120s}") lease: Duration,
    @Value("\${app.trading-journal.request-timeout:20s}") requestTimeout: Duration
) {
    private val jdbc: JdbcTemplate
    private val transactions: TransactionTemplate
    private val lease: Duration

    init {
        require(lease.compareTo(requestTimeout.plusSeconds(5)) > 0) { "Trading journal execution lease must exceed the HTTP timeout by more than 5 seconds." }
        this.jdbc = jdbc
        this.transactions = TransactionTemplate(transactionManager)
        this.lease = lease
    }

    fun claimNext(owner: String?): Optional<Claim>? {
        return transactions.execute<Optional<Claim>?>(TransactionCallback { transaction: TransactionStatus ->
            val jobs: MutableList<Claim> = jdbc.query<Claim>(
                """select j.id, j.connection_id, c.user_account_id, j.sync_type,
    case when j.status = 'WAITING_QUOTA' then clock_timestamp()
         else coalesce(j.execution_as_of, j.rate_limit_as_of, j.requested_to) end as as_of
from trading_sync_job j join trading_exchange_connection c on c.id = j.connection_id
where ((j.status = 'QUEUED' and j.available_at <= clock_timestamp())
    or (j.status = 'WAITING_RATE_LIMIT' and j.rate_limit_retry_at <= clock_timestamp())
    or (j.status = 'RUNNING' and j.execution_lease_until <= clock_timestamp())
    or (j.status = 'WAITING_QUOTA' and j.archive_retry_at <= clock_timestamp()
        and not exists (select 1 from trading_sync_job active
            where active.connection_id = j.connection_id and active.id <> j.id
              and active.status in ('QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT'))))
order by j.created_at, j.id limit 1 for update of c, j skip locked""", RowMapper { rs: ResultSet?, row: Int ->
                    Claim(
                        rs!!.getObject<UUID?>("id", UUID::class.java),
                        rs.getLong("connection_id"),
                        rs.getLong("user_account_id"),
                        rs.getString("sync_type"),
                        rs.getTimestamp("as_of").toInstant(),
                        owner,
                        UUID.randomUUID()
                    )
                })
            if (jobs.isEmpty()) return@TransactionCallback Optional.empty<Claim>()
            val job: Claim = jobs.first()
            jdbc.update(
                """update trading_sync_job set status = 'RUNNING', execution_owner = ?, execution_token = ?,
    execution_lease_until = clock_timestamp() + (? * interval '1 millisecond'),
    execution_as_of = ?, started_at = coalesce(started_at, clock_timestamp()),
    completed_at = null, error_code = null, error_permission_types = null,
    rate_limit_retry_at = null where id = ?""", owner, job.token, lease.toMillis(), Timestamp.from(job.asOf), job.id
            )
            Optional.of<Claim>(job)
        })
    }

    /** Hold the job row through the mutation, so reclaim and stale writes cannot race.  */
    @Suppress("UNCHECKED_CAST")
    fun <T> withOwnership(job: Claim, action: Supplier<T>): T {
        return transactions.execute<T?>(TransactionCallback { transaction: TransactionStatus ->
            val renewed = jdbc.update(
                """update trading_sync_job
set execution_lease_until = clock_timestamp() + (? * interval '1 millisecond')
where id = ? and execution_owner = ? and execution_token = ? and status = 'RUNNING'
    and execution_lease_until > clock_timestamp()""", lease.toMillis(), job.id, job.owner, job.token
            )
            if (renewed != 1) throw ExecutionStoppedException()
            val result = action.get()
            // Long DB rebuilds keep the row locked; renew again before releasing that lock.
            jdbc.update(
                """update trading_sync_job set execution_lease_until = clock_timestamp() + (? * interval '1 millisecond')
where id = ? and execution_token = ? and status = 'RUNNING'""", lease.toMillis(), job.id, job.token
            )
            result
        }) as T
    }

    fun defer(job: Claim, retryAt: Instant) {
        withOwnership<Int?>(job, Supplier {
            jdbc.update(
                """update trading_sync_job set status = 'QUEUED', available_at = ? where id = ?""", Timestamp.from(retryAt), job.id
            )
        })
    }

    fun release(job: Claim) {
        jdbc.update(
            """update trading_sync_job set status = case when status = 'RUNNING' then 'QUEUED' else status end,
    execution_owner = null, execution_token = null, execution_lease_until = null
where id = ? and execution_owner = ? and execution_token = ?""", job.id, job.owner, job.token
        )
    }

    @kotlin.jvm.JvmRecord
    data class Claim(
        val id: UUID?, val connectionId: Long, val userAccountId: Long, val type: String?, val asOf: Instant?,
        val owner: String?, val token: UUID?
    )

    class ExecutionStoppedException : RuntimeException()
}
