package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("medium")
@SpringBootTest
@Transactional
class CommunityPostSummaryProjectionIntegrationTest {
    private final CommunityPostRepository postRepository;
    private final UserAccountRepository userRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    CommunityPostSummaryProjectionIntegrationTest(
        CommunityPostRepository postRepository,
        UserAccountRepository userRepository,
        ObjectMapper objectMapper
    ) {
        this.postRepository = postRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
    }

    @Test
    void listProjectionLoadsPreviewWithoutMaterializingDetailDto() throws Exception {
        String suffix = UUID.randomUUID().toString();
        UserAccount author = userRepository.saveAndFlush(new UserAccount(
            "summary-" + suffix,
            "summary-" + suffix + "@example.com",
            true,
            "sa-" + suffix.substring(0, 12),
            "Summary Author",
            null,
            Instant.now()
        ));
        CommunityPost saved = postRepository.saveAndFlush(new CommunityPost(
            CommunityCategory.FREE,
            author,
            "summary title",
            objectMapper.readTree("{\"type\":\"doc\",\"content\":[]}"),
            "summary preview",
            1
        ));

        CommunityPostSummaryProjection projection = postRepository.findByCategoryAndDeletedAtIsNull(
            CommunityCategory.FREE,
            PageRequest.of(0, 100),
            CommunityPostSummaryProjection.class
        ).stream().filter(value -> value.getId().equals(saved.getId())).findFirst().orElseThrow();

        assertThat(projection.getTitle()).isEqualTo("summary title");
        assertThat(projection.getContentText()).isEqualTo("summary preview");
        assertThat(projection.getAuthor().getId()).isEqualTo(author.getId());
    }
}
