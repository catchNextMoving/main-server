package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.chat.service.ChatService;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("medium")
@SpringBootTest
class ChartSearchRateLimitIntegrationTest {

    private static final String SCHEMA = "search_limit_it_" + UUID.randomUUID().toString().replace("-", "");
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    @Autowired private ChatService chatService;
    @Autowired private ChartSearchRequestRepository searchRepository;
    @Autowired private UserAccountRepository userRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactionTemplate;
    @MockitoBean private ChartSearchJobLauncher jobLauncher;
    @MockitoBean private ChartSearchStreamService streamService;
    @MockitoBean private ChartSearchRecoveryService recoveryService;
    @MockitoBean private ChatAttachmentStorage attachmentStorage;
    @MockitoBean private Clock clock;

    @DynamicPropertySource
    static void isolatedSchema(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = System.getenv("TEST_DB_URL");
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA + ",public";
        });
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @AfterAll
    static void cleanIsolatedSchema() {
        assertThat(SCHEMA).matches("search_limit_it_[a-f0-9]{32}");
        Flyway.configure().dataSource(
            System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USERNAME"), System.getenv("TEST_DB_PASSWORD")
        ).schemas(SCHEMA).defaultSchema(SCHEMA).cleanDisabled(false).load().clean();
    }

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        when(attachmentStorage.storeImage(any(), any(), any())).thenAnswer(invocation -> {
            String key = "test/" + UUID.randomUUID() + ".jpg";
            return new StoredChatAttachment(
                "IMAGE", "LOCAL", key, "chart.jpg", "image/jpeg", 1L,
                1, 1, "test-sha", null, List.of(key), null
            );
        });
    }

    @Test
    void acceptsTwentyThenRejectsBothEntryPointsWithoutSavingOrLaunching() {
        UserAccount user = user();
        long threadId = history(user, 19);
        long twentiethThread = start(user);
        finish(user, "FAILED");
        clearInvocations(jobLauncher);
        long threadsBefore = count("chat_thread");
        long messagesBefore = count("chat_message");
        long attachmentsBefore = count("chat_attachment");

        assertRateLimited(() -> start(user));
        assertRateLimited(() -> chatService.createUserMessage(
            user.getGoogleSub(), threadId, "", null, List.of(image())
        ));

        assertThat(countSearches(user)).isEqualTo(20);
        assertThat(count("chat_thread")).isEqualTo(threadsBefore);
        assertThat(count("chat_message")).isEqualTo(messagesBefore);
        assertThat(count("chat_attachment")).isEqualTo(attachmentsBefore);
        verify(jobLauncher, never()).launch(any());

        chatService.createUserMessage(user.getGoogleSub(), twentiethThread, "text only", null, List.of());
        chatService.messages(user.getGoogleSub(), twentiethThread, null, 20);
        assertThat(countSearches(user)).isEqualTo(20);
    }

    @Test
    void releasesASlotAtExactlySixtyMinutesAndKeepsAccountsIndependent() {
        UserAccount user = user();
        history(user, 20);
        assertRateLimited(() -> start(user));
        Long oldestId = jdbc.queryForObject(
            "select min(id) from chart_search_request where user_id = ?", Long.class, user.getId()
        );
        jdbc.update("update chart_search_request set created_at = ? where id = ?",
            java.sql.Timestamp.from(NOW.minusSeconds(3600)), oldestId);

        start(user);
        assertThat(countSearches(user)).isEqualTo(21);
        start(user());
    }

    @Test
    void deletedThreadsAndAllTerminalStatusesStillConsumeQuota() {
        UserAccount user = user();
        long lastThread = history(user, 20);
        jdbc.update("""
            update chart_search_request
            set status = case mod(id, 4)
                when 0 then 'FAILED' when 1 then 'CANCELLED'
                when 2 then 'NEEDS_INPUT' else 'SUCCEEDED' end
            where user_id = ?
            """, user.getId());
        chatService.deleteThread(user.getGoogleSub(), lastThread);

        assertRateLimited(() -> start(user));
        assertThat(countSearches(user)).isEqualTo(20);
    }

    @Test
    void adminsExceedTwentyButStillKeepTheConcurrencyLimit() {
        UserAccount admin = user();
        jdbc.update("update user_account set role = 'ADMIN' where id = ?", admin.getId());
        history(admin, 21);
        start(admin);
        start(admin);

        assertThatThrownBy(() -> start(admin)).isInstanceOfSatisfying(ChatApiException.class, exception ->
            assertThat(exception.getCode()).isEqualTo("ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED"));
        assertThat(countSearches(admin)).isEqualTo(23);
    }

    @Test
    void rollingBackAnAcceptedSearchDoesNotConsumeQuotaOrLaunchWork() {
        UserAccount user = user();
        history(user, 19);
        clearInvocations(jobLauncher);

        transactionTemplate.executeWithoutResult(status -> {
            start(user);
            status.setRollbackOnly();
        });

        assertThat(countSearches(user)).isEqualTo(19);
        verify(jobLauncher, never()).launch(any());
        start(user);
        assertThat(countSearches(user)).isEqualTo(20);
    }

    @Test
    void simultaneousRequestsForTheLastSlotAcceptExactlyOne() throws Exception {
        UserAccount user = user();
        history(user, 19);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> concurrentStart(user, ready, start));
            var second = executor.submit(() -> concurrentStart(user, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder("ACCEPTED", "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED");
        }
        assertThat(countSearches(user)).isEqualTo(20);
    }

    @Test
    void recentStartsQueryIsBoundedAndOrderedNewestFirst() {
        UserAccount user = user();
        history(user, 3);
        List<Long> ids = jdbc.queryForList(
            "select id from chart_search_request where user_id = ? order by id", Long.class, user.getId()
        );
        for (int index = 0; index < ids.size(); index++) {
            jdbc.update("update chart_search_request set created_at = ? where id = ?",
                java.sql.Timestamp.from(NOW.minusSeconds(30 - index * 10)), ids.get(index));
        }

        assertThat(searchRepository.findRecentCreatedAtByUserId(
            user.getId(), NOW.minusSeconds(3600), PageRequest.of(0, 2)
        )).containsExactly(NOW.minusSeconds(10), NOW.minusSeconds(20));
    }

    private String concurrentStart(UserAccount user, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent start timed out.");
        try {
            start(user);
            return "ACCEPTED";
        } catch (ChatApiException exception) {
            return exception.getCode();
        }
    }

    private long history(UserAccount user, int count) {
        long lastThread = 0;
        for (int index = 0; index < count; index++) {
            lastThread = start(user);
            finish(user, "FAILED");
        }
        jdbc.update("update chart_search_request set created_at = ? where user_id = ?",
            java.sql.Timestamp.from(NOW.minusSeconds(30)), user.getId());
        return lastThread;
    }

    private void finish(UserAccount user, String status) {
        jdbc.update("update chart_search_request set status = ? where user_id = ?", status, user.getId());
    }

    private long start(UserAccount user) {
        return chatService.createThread(user.getGoogleSub(), "Rate limit test", "", null, List.of(image())).id();
    }

    private MockMultipartFile image() {
        return new MockMultipartFile("images", "chart.jpg", "image/jpeg", new byte[] { 1 });
    }

    private UserAccount user() {
        String suffix = UUID.randomUUID().toString();
        return userRepository.saveAndFlush(new UserAccount(
            "search-limit-" + suffix, suffix + "@example.com", true,
            "limit-" + suffix.substring(0, 8), "Search Limit Test", null, NOW
        ));
    }

    private long countSearches(UserAccount user) {
        return jdbc.queryForObject(
            "select count(*) from chart_search_request where user_id = ?", Long.class, user.getId()
        );
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private void assertRateLimited(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ChatApiException.class, exception -> {
            assertThat(exception.getStatus().value()).isEqualTo(429);
            assertThat(exception.getCode()).isEqualTo("ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED");
            assertThat(exception.getDetails()).containsEntry("maxRequests", 20);
        });
    }
}
