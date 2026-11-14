package wcwdfu.weasel.admin.batch.service

import java.util.UUID

import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.*

@Tag("medium")
@SpringBootTest
@Transactional
class ManualMonthlyRecoveryPersistenceTest {
    @Autowired
    private lateinit var entityManager: EntityManager

    @Autowired
    private lateinit var repository: DailyMarketDataManualRequestRepository

    @Test
    fun monthlyScopeAndLifecycleRoundTripThroughExistingSchema() {
        val now = Instant.now()
        val suffix: String? = UUID.randomUUID().toString()
        val user = UserAccount(suffix, suffix + "@example.com", true, "테스트관리자", "Admin", null, now)
        entityManager.persist(user)
        entityManager.flush()
        val request: DailyMarketDataManualRequest = repository.saveAndFlush<DailyMarketDataManualRequest>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest.monthly(
                YearMonth.of(2023, 7),
                mutableListOf<kotlin.String>("SPOT"),
                wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode.ALL,
                mutableListOf<kotlin.String>(),
                user.id,
                user.email,
                "monthly test",
                now
            )
        )
        request.markLaunchRequested(now)
        request.markWaitingForLock()
        repository.flush()
        entityManager.clear()

        val stored = repository.findById(request.id!!).orElseThrow()
        Assertions.assertThat<DailyMarketDataManualRequestPeriodType?>(stored.periodType).isEqualTo(
            DailyMarketDataManualRequestPeriodType.MONTHLY
        )
        Assertions.assertThat(stored.targetDay).isNull()
        Assertions.assertThat(stored.targetMonth).isEqualTo(LocalDate.of(2023, 7, 1))
        Assertions.assertThat<String?>(stored.getSymbols()).isEmpty()
        Assertions.assertThat<DailyMarketDataManualSymbolSelectionMode?>(stored.symbolSelectionMode).isEqualTo(
            DailyMarketDataManualSymbolSelectionMode.ALL
        )
        Assertions.assertThat<DailyMarketDataManualRequestStatus?>(stored.status).isEqualTo(
            DailyMarketDataManualRequestStatus.WAITING_FOR_LOCK
        )
        stored.markRunning(now.plusSeconds(1))
        stored.complete(true, true, now.plusSeconds(2), null)
        repository.flush()
        entityManager.clear()
        Assertions.assertThat<DailyMarketDataManualRequestStatus?>(
            repository.findById(request.id!!).orElseThrow().status
        )
            .isEqualTo(DailyMarketDataManualRequestStatus.COMPLETED_WITH_WARNINGS)
    }
}
