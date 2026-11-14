package wcwdfu.weasel.chat.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.infra.ChatAttachmentRepository
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage
import wcwdfu.weasel.chat.storage.ImageStorageOptions
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import java.util.function.Function
import java.util.function.Predicate
import java.util.function.Supplier
import java.util.stream.Collectors

@Service
class ChatAttachmentService(
    private val attachmentRepository: ChatAttachmentRepository,
    private val attachmentStorage: ChatAttachmentStorage
) {
    fun content(userId: Long?, attachmentId: Long, variant: String?): StoredChatAttachmentContent? {
        val attachment = attachmentRepository.findByIdAndMessageThreadUserAccountId(
            attachmentId,
            userId
        )
            .filter(Predicate { candidate: ChatAttachment -> !candidate.isImageReplacementRequired })
            .orElseThrow<ChatApiException>(Supplier {
                ChatApiException(
                    HttpStatus.NOT_FOUND,
                    "CHAT_ATTACHMENT_NOT_FOUND",
                    "Chat attachment was not found.",
                    java.util.Map.of<String, Any?>("attachmentId", attachmentId)
                )
            })
        val attachmentVariant = resolveVariant(attachment, variant)
        return attachmentStorage.load(
            attachment.storageProvider!!,
            attachmentVariant.storageKey!!,
            attachmentVariant.mimeType,
            attachmentVariant.fileSizeBytes
        )
    }

    fun storeImages(userId: Long?, images: MutableList<MultipartFile>): MutableList<StoredChatAttachment> {
        val storedImages: MutableList<StoredChatAttachment> = ArrayList<StoredChatAttachment>()
        try {
            for (image in images) {
                val options = if (storedImages.isEmpty())
                    ImageStorageOptions.withHighQualityVariant()
                else
                    ImageStorageOptions.standard()
                storedImages.add(attachmentStorage.storeImage(userId, image, options))
            }
            return storedImages
        } catch (exception: RuntimeException) {
            deleteStored(storedImages)
            throw exception
        }
    }

    fun saveAttachments(
        message: ChatMessage?,
        storedAttachments: MutableList<StoredChatAttachment>
    ): MutableList<ChatAttachment> {
        val attachments = storedAttachments.stream()
            .map<ChatAttachment> { stored: StoredChatAttachment -> toAttachment(message, stored) }
            .toList()
        if (!attachments.isEmpty()) attachmentRepository.saveAll<ChatAttachment>(attachments)
        attachmentRepository.flush()
        return attachments
    }

    fun attachmentsByMessageId(messageIds: MutableCollection<Long>): MutableMap<Long, MutableList<ChatAttachment>> {
        if (messageIds.isEmpty()) return java.util.Map.of<Long?, MutableList<ChatAttachment>?>()
        return attachmentRepository.findByMessageIdInOrderByIdAsc(messageIds)
            .stream()
            .collect(Collectors.groupingBy(Function { attachment: ChatAttachment ->
                attachment.message!!.id
            }))
    }

    fun attachmentsForMessage(messageId: Long): MutableList<ChatAttachment>? {
        return attachmentRepository.findByMessageIdInOrderByIdAsc(java.util.List.of<Long>(messageId))
    }

    fun deleteStoredForThreadAfterCommit(threadId: Long?) {
        val references: MutableSet<StorageReference> = LinkedHashSet<StorageReference>()
        for (attachment in attachmentRepository.findByMessageThreadIdOrderByIdAsc(threadId)) {
            references.addAll(storageReferences(attachment))
        }
        if (references.isEmpty()) return

        val cleanup = Runnable {
            references.forEach({ reference: StorageReference ->
                attachmentStorage.delete(
                    reference.storageProvider,
                    reference.storageKey!!
                )
            }
            )
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cleanup.run()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { cleanup.run() }
        })
    }

    fun deleteStored(storedAttachments: MutableList<StoredChatAttachment>) {
        for (storedAttachment in storedAttachments) {
            if (storedAttachment.storageKeys == null || storedAttachment.storageKeys.isEmpty()) {
                attachmentStorage.delete(storedAttachment.storageProvider, storedAttachment.storageKey!!)
                continue
            }
            for (storageKey in storedAttachment.storageKeys) {
                attachmentStorage.delete(storedAttachment.storageProvider, storageKey)
            }
        }
    }

    fun deleteStoredContent(attachment: ChatAttachment) {
        for (reference in storageReferences(attachment)) {
            attachmentStorage.delete(reference.storageProvider, reference.storageKey!!)
        }
    }

    private fun storageReferences(attachment: ChatAttachment): MutableSet<StorageReference> {
        val references: MutableSet<StorageReference> = LinkedHashSet<StorageReference>()
        references.add(StorageReference(attachment.storageProvider, attachment.storageKey))

        val variantsObject = attachment.metadataJson?.get("variants")
        if (variantsObject !is MutableMap<*, *>) return references
        for (variantObject in variantsObject.values) {
            if (variantObject !is MutableMap<*, *>) continue
            val storageKey = stringValue(variantObject.get("storageKey"))
            if (storageKey != null) references.add(StorageReference(attachment.storageProvider, storageKey))
        }
        return references
    }

    private fun toAttachment(message: ChatMessage?, stored: StoredChatAttachment): ChatAttachment {
        return ChatAttachment(
            message,
            attachmentType(stored.type),
            stored.storageProvider!!.uppercase(),
            stored.storageKey,
            blankToNull(stored.originalFilename),
            stored.mimeType,
            stored.fileSizeBytes,
            stored.width,
            stored.height,
            blankToNull(stored.sha256),
            stored.metadataJson
        )
    }

    private fun resolveVariant(attachment: ChatAttachment, requestedVariant: String?): AttachmentVariant {
        val variant = if (requestedVariant == null || requestedVariant.isJavaBlank())
            "display"
        else
            requestedVariant.trim { it <= ' ' }.lowercase()
        if ("display" == variant) {
            return AttachmentVariant(
                attachment.storageKey,
                attachment.mimeType,
                attachment.fileSizeBytes
            )
        }
        if ("preview" != variant) {
            throw ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_INVALID_ATTACHMENT_VARIANT",
                "Unsupported attachment variant.",
                java.util.Map.of<String, Any?>("variant", requestedVariant)
            )
        }

        val variantsObject = attachment.metadataJson?.get("variants")
        if (variantsObject !is MutableMap<*, *>) throw variantNotFound(attachment.id!!, variant)
        val previewObject: Any? = variantsObject.get("preview")
        if (previewObject !is MutableMap<*, *>) throw variantNotFound(attachment.id!!, variant)
        val storageKey = stringValue(previewObject.get("storageKey"))
        val mimeType = stringValue(previewObject.get("mimeType"))
        val fileSizeBytes = longValue(previewObject.get("fileSizeBytes"))
        if (storageKey == null || mimeType == null || fileSizeBytes == null) {
            throw variantNotFound(attachment.id!!, variant)
        }
        return AttachmentVariant(storageKey, mimeType, fileSizeBytes)
    }

    private fun variantNotFound(attachmentId: Long, variant: String): ChatApiException {
        return ChatApiException(
            HttpStatus.NOT_FOUND,
            "CHAT_ATTACHMENT_VARIANT_NOT_FOUND",
            "Chat attachment variant was not found.",
            java.util.Map.of<String, Any?>("attachmentId", attachmentId, "variant", variant)
        )
    }

    private fun stringValue(value: Any?): String? {
        if (value == null) return null
        val string = value.toString()
        return (if (string.isJavaBlank()) null else string)
    }

    private fun longValue(value: Any?): Long? {
        if (value is Number) return value.toLong()
        if (value is String && !value.isJavaBlank()) {
            try { return value.toLong() } catch (ignored: NumberFormatException) {
                return null
            }
        }
        return null
    }

    private fun attachmentType(value: String?): ChatAttachmentType {
        if (value == null || value.isJavaBlank()) return ChatAttachmentType.IMAGE
        try {
            return ChatAttachmentType.valueOf(value.trim { it <= ' ' }.uppercase())
        } catch (exception: IllegalArgumentException) {
            throw ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_INVALID_REQUEST",
                "Unsupported attachment type.",
                java.util.Map.of<String, Any?>("type", value)
            )
        }
    }

    private fun blankToNull(value: String?): String? {
        if (value == null || value.isJavaBlank()) return null
        return value.trim { it <= ' ' }
    }

    @kotlin.jvm.JvmRecord
    private data class AttachmentVariant(
        val storageKey: String?,
        val mimeType: String?,
        val fileSizeBytes: Long
    )

    @kotlin.jvm.JvmRecord
    private data class StorageReference(
        val storageProvider: String?,
        val storageKey: String?
    )
}
