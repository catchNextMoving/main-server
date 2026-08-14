package wcwdfu.weasel.community.service;

import tools.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.community.api.request.CommunityNoticeContentRequest;
import wcwdfu.weasel.community.api.response.CommunityFieldError;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityNoticeContent;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository;

@Service
public class CommunityPostContentService {
    private final CommunityRichTextValidator richTextValidator;
    private final CommunityNoticeContentRepository noticeContentRepository;

    public CommunityPostContentService(
        CommunityRichTextValidator richTextValidator,
        CommunityNoticeContentRepository noticeContentRepository
    ) {
        this.richTextValidator = richTextValidator;
        this.noticeContentRepository = noticeContentRepository;
    }

    public ValidatedPostContents validate(
        CommunityCategory category,
        String title,
        JsonNode contentDocument,
        Integer contentSchemaVersion,
        Map<String, CommunityNoticeContentRequest> noticeContents,
        List<UUID> attachmentIds
    ) {
        ValidatedPostContents validated = category == CommunityCategory.NOTICES
            ? validateNotice(title, contentDocument, contentSchemaVersion, noticeContents)
            : validateGeneral(title, contentDocument, contentSchemaVersion, noticeContents);
        validateInlineAttachments(validated.referencedAttachmentIds(), attachmentIds);
        return validated;
    }

    public void saveNoticeContents(
        CommunityPost post,
        Map<String, CommunityRichTextValidator.ValidatedRichText> contents
    ) {
        if (contents.isEmpty()) return;
        noticeContentRepository.saveAll(contents.entrySet().stream().map(entry -> {
            CommunityRichTextValidator.ValidatedRichText value = entry.getValue();
            return new CommunityNoticeContent(
                post,
                entry.getKey(),
                value.title(),
                value.contentDocument(),
                value.contentText(),
                value.contentSchemaVersion()
            );
        }).toList());
    }

    public void replaceNoticeContents(
        CommunityPost post,
        Map<String, CommunityRichTextValidator.ValidatedRichText> contents
    ) {
        noticeContentRepository.deleteAllByPostId(post.getId());
        noticeContentRepository.flush();
        saveNoticeContents(post, contents);
    }

    private ValidatedPostContents validateGeneral(
        String title,
        JsonNode contentDocument,
        Integer contentSchemaVersion,
        Map<String, CommunityNoticeContentRequest> noticeContents
    ) {
        if (noticeContents != null && !noticeContents.isEmpty()) {
            throw invalidField("noticeContents", "일반 게시글에는 다국어 운영자 콘텐츠를 보낼 수 없습니다.");
        }
        CommunityRichTextValidator.ValidatedRichText general = richTextValidator.validate(
            "", title, contentDocument, contentSchemaVersion
        );
        return new ValidatedPostContents(general, Map.of(), general.referencedAttachmentIds());
    }

    private ValidatedPostContents validateNotice(
        String title,
        JsonNode contentDocument,
        Integer contentSchemaVersion,
        Map<String, CommunityNoticeContentRequest> noticeContents
    ) {
        if (title != null || contentDocument != null || contentSchemaVersion != null) {
            throw invalidField("title", "운영자의 글은 noticeContents에 한국어와 영어 콘텐츠를 보내야 합니다.");
        }
        if (noticeContents == null || !noticeContents.keySet().equals(Set.of("ko", "en"))) {
            throw invalidField("noticeContents", "운영자의 글은 ko와 en 콘텐츠를 모두 포함해야 합니다.");
        }
        Map<String, CommunityRichTextValidator.ValidatedRichText> validated = new LinkedHashMap<>();
        Set<UUID> referenced = new HashSet<>();
        for (String locale : List.of("ko", "en")) {
            CommunityNoticeContentRequest value = noticeContents.get(locale);
            CommunityRichTextValidator.ValidatedRichText content = richTextValidator.validate(
                "noticeContents." + locale,
                value.title(),
                value.contentDocument(),
                value.contentSchemaVersion()
            );
            validated.put(locale, content);
            referenced.addAll(content.referencedAttachmentIds());
        }
        return new ValidatedPostContents(null, Map.copyOf(validated), Set.copyOf(referenced));
    }

    private void validateInlineAttachments(Set<UUID> referencedIds, List<UUID> attachmentIds) {
        Set<UUID> requested = attachmentIds == null ? Set.of() : new HashSet<>(attachmentIds);
        if (!requested.containsAll(referencedIds)) {
            throw invalidField(
                "contentDocument",
                "본문 image 노드의 attachmentId는 attachmentIds에도 포함되어야 합니다."
            );
        }
    }

    private CommunityApiException invalidField(String field, String reason) {
        return new CommunityApiException(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "입력값을 확인해 주세요.",
            List.of(new CommunityFieldError(field, reason))
        );
    }

    public record ValidatedPostContents(
        CommunityRichTextValidator.ValidatedRichText general,
        Map<String, CommunityRichTextValidator.ValidatedRichText> notices,
        Set<UUID> referencedAttachmentIds
    ) {
    }
}
