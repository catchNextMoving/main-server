package wcwdfu.weasel.community.service

import java.util.HashSet
import java.util.LinkedHashMap
import java.util.UUID

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import wcwdfu.weasel.community.api.request.CommunityNoticeContentRequest
import wcwdfu.weasel.community.api.response.CommunityFieldError
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityNoticeContent
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository
import wcwdfu.weasel.community.service.CommunityRichTextValidator.ValidatedRichText
import java.util.*

@Service
class CommunityPostContentService(
    private val richTextValidator: CommunityRichTextValidator,
    private val noticeContentRepository: CommunityNoticeContentRepository
) {
    fun validate(
        category: CommunityCategory?,
        title: String?,
        contentDocument: JsonNode?,
        contentSchemaVersion: Int?,
        noticeContents: MutableMap<String, CommunityNoticeContentRequest>?,
        attachmentIds: MutableList<UUID>?
    ): ValidatedPostContents {
        val validated = if (category == CommunityCategory.NOTICES)
            validateNotice(title, contentDocument, contentSchemaVersion, noticeContents)
        else
            validateGeneral(title, contentDocument, contentSchemaVersion, noticeContents)
        validateInlineAttachments(validated.referencedAttachmentIds, attachmentIds)
        return validated
    }

    fun saveNoticeContents(
        post: CommunityPost?,
        contents: MutableMap<String, ValidatedRichText>
    ) {
        if (contents.isEmpty()) return
        noticeContentRepository.saveAll<CommunityNoticeContent>(
            contents.entries.stream()
                .map<CommunityNoticeContent> { entry: MutableMap.MutableEntry<String, ValidatedRichText>? ->
                    val value = entry!!.value
                    CommunityNoticeContent(
                        post,
                        entry.key,
                        value.title,
                        value.contentDocument,
                        value.contentText,
                        value.contentSchemaVersion
                    )
                }.toList()
        )
    }

    fun replaceNoticeContents(
        post: CommunityPost,
        contents: MutableMap<String, ValidatedRichText>
    ) {
        noticeContentRepository.deleteAllByPostId(post.id)
        noticeContentRepository.flush()
        saveNoticeContents(post, contents)
    }

    private fun validateGeneral(
        title: String?,
        contentDocument: JsonNode?,
        contentSchemaVersion: Int?,
        noticeContents: MutableMap<String, CommunityNoticeContentRequest>?
    ): ValidatedPostContents {
        if (noticeContents != null && !noticeContents.isEmpty()) {
            throw invalidField("noticeContents", "일반 게시글에는 다국어 운영자 콘텐츠를 보낼 수 없습니다.")
        }
        val general = richTextValidator.validate(
            "", title, contentDocument, contentSchemaVersion
        )
        return ValidatedPostContents(general, java.util.Map.of<String, ValidatedRichText>(), general.referencedAttachmentIds)
    }

    private fun validateNotice(
        title: String?,
        contentDocument: JsonNode?,
        contentSchemaVersion: Int?,
        noticeContents: MutableMap<String, CommunityNoticeContentRequest>?
    ): ValidatedPostContents {
        if (title != null || contentDocument != null || contentSchemaVersion != null) {
            throw invalidField("title", "운영자의 글은 noticeContents에 한국어와 영어 콘텐츠를 보내야 합니다.")
        }
        if (noticeContents == null || noticeContents.keys != mutableSetOf<String>("ko", "en")) {
            throw invalidField("noticeContents", "운영자의 글은 ko와 en 콘텐츠를 모두 포함해야 합니다.")
        }
        val validated: MutableMap<String, ValidatedRichText> = LinkedHashMap<String, ValidatedRichText>()
        val referenced: MutableSet<UUID> = HashSet<UUID>()
        for (locale in mutableListOf<String>("ko", "en")) {
            val value: CommunityNoticeContentRequest = noticeContents.get(locale)!!
            val content = richTextValidator.validate(
                "noticeContents." + locale,
                value.title,
                value.contentDocument,
                value.contentSchemaVersion
            )
            validated.put(locale, content)
            referenced.addAll(requireNotNull(content.referencedAttachmentIds))
        }
        return ValidatedPostContents(
            null,
            java.util.Map.copyOf<String, ValidatedRichText>(validated),
            java.util.Set.copyOf<UUID>(referenced)
        )
    }

    private fun validateInlineAttachments(referencedIds: MutableSet<UUID>?, attachmentIds: MutableList<UUID>?) {
        val requested: MutableSet<UUID> =
            if (attachmentIds == null) mutableSetOf<UUID>() else HashSet<UUID>(attachmentIds)
        if (!requested.containsAll(referencedIds!!)) {
            throw invalidField(
                "contentDocument",
                "본문 image 노드의 attachmentId는 attachmentIds에도 포함되어야 합니다."
            )
        }
    }

    private fun invalidField(field: String?, reason: String?): CommunityApiException {
        return CommunityApiException(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "입력값을 확인해 주세요.",
            java.util.List.of<CommunityFieldError>(CommunityFieldError(field, reason))
        )
    }

    @kotlin.jvm.JvmRecord
    data class ValidatedPostContents(
        val general: ValidatedRichText?,
        val notices: MutableMap<String, ValidatedRichText>?,
        val referencedAttachmentIds: MutableSet<UUID>?
    )
}
