package wcwdfu.weasel.tradingjournal.service

import java.util.Optional

import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException
import java.time.Instant
import java.util.*
import java.util.function.Supplier

@Component
class TradingJournalExecution(private val jobs: TradingJournalJobRepository) {
    private val current = ThreadLocal<Claim?>()

    @kotlin.concurrent.Volatile
    final var isDraining: Boolean = false
        private set

    @EventListener(ContextClosedEvent::class)
    @Synchronized
    fun beginDrain() { this.isDraining = true }

    @Synchronized
    fun claimNext(owner: String?): Optional<Claim>? {
        return if (this.isDraining) Optional.empty<Claim>() else jobs.claimNext(owner)
    }

    fun requireAccepting() {
        if (this.isDraining) throw TradingJournalApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "TRADING_SYNC_WORKER_DRAINING", "The server is shutting down. Retry on the active server."
        )
    }

    fun inJob(job: Claim?, action: Runnable) {
        check(current.get() == null) { "Nested trading journal execution." }
        current.set(job)
        try {
            check()
            action.run()
        } finally {
            current.remove()
        }
    }

    /** Check before each external request, including each pagination request.  */
    fun check() {
        if (current.get() == null) return
        if (this.isDraining || Thread.currentThread().isInterrupted()) throw ExecutionStoppedException()
        write(Runnable {})
    }

    fun <T> write(action: Supplier<T>): T {
        val job = current.get()
        return if (job == null) action.get() else jobs.withOwnership<T>(job, action)
    }

    fun write(action: Runnable) {
        write<Any?>(Supplier {
            action.run()
            null
        })
    }

    fun defer(retryAt: Instant?) { jobs.defer(current.get()!!, retryAt!!) }
}
