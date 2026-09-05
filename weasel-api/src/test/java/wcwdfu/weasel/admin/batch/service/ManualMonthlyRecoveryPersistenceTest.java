package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestPeriodType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Tag("medium")
@SpringBootTest
@Transactional
class ManualMonthlyRecoveryPersistenceTest {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private DailyMarketDataManualRequestRepository repository;

    @Test
    void monthlyScopeAndLifecycleRoundTripThroughExistingSchema() {
        Instant now = Instant.now();
        String suffix = UUID.randomUUID().toString();
        var user = new UserAccount(suffix, suffix + "@example.com", true, "테스트관리자", "Admin", null, now);
        entityManager.persist(user);
        entityManager.flush();
        var request = repository.saveAndFlush(DailyMarketDataManualRequest.monthly(
            YearMonth.of(2023, 7), List.of("SPOT"), DailyMarketDataManualSymbolSelectionMode.ALL,
            List.of(), user.getId(), user.getEmail(), "monthly test", now
        ));
        request.markLaunchRequested(now);
        request.markWaitingForLock();
        repository.flush();
        entityManager.clear();

        var stored = repository.findById(request.getId()).orElseThrow();
        assertThat(stored.getPeriodType()).isEqualTo(DailyMarketDataManualRequestPeriodType.MONTHLY);
        assertThat(stored.getTargetDay()).isNull();
        assertThat(stored.getTargetMonth()).isEqualTo(LocalDate.of(2023, 7, 1));
        assertThat(stored.getSymbols()).isEmpty();
        assertThat(stored.getSymbolSelectionMode()).isEqualTo(DailyMarketDataManualSymbolSelectionMode.ALL);
        assertThat(stored.getStatus()).isEqualTo(DailyMarketDataManualRequestStatus.WAITING_FOR_LOCK);
        stored.markRunning(now.plusSeconds(1));
        stored.complete(true, true, now.plusSeconds(2), null);
        repository.flush();
        entityManager.clear();
        assertThat(repository.findById(request.getId()).orElseThrow().getStatus())
            .isEqualTo(DailyMarketDataManualRequestStatus.COMPLETED_WITH_WARNINGS);
    }
}
