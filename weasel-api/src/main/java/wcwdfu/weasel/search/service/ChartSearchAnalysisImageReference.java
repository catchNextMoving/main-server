package wcwdfu.weasel.search.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.chat.storage.StoredImageVariant;

record ChartSearchAnalysisImageReference(
    String storageProvider,
    String storageKey,
    String filename,
    String mimeType,
    long fileSizeBytes
) {

    static Map<String, Object> jsonFrom(List<StoredChatAttachment> storedAttachments) {
        if (storedAttachments == null || storedAttachments.isEmpty()) {
            return null;
        }
        StoredImageVariant variant = storedAttachments.get(0).highQualityVariant();
        if (variant == null) {
            return null;
        }

        Map<String, Object> value = new LinkedHashMap<>();
        value.put("storageProvider", variant.storageProvider());
        value.put("storageKey", variant.storageKey());
        value.put("filename", variant.filename());
        value.put("mimeType", variant.mimeType());
        value.put("fileSizeBytes", variant.fileSizeBytes());
        value.put("width", variant.width());
        value.put("height", variant.height());
        value.put("sha256", variant.sha256());
        return value;
    }

    static Optional<ChartSearchAnalysisImageReference> fromJson(
        Map<String, Object> value,
        String fallbackFilename
    ) {
        if (value == null || value.isEmpty() || value.get("deletedAt") != null) {
            return Optional.empty();
        }

        String storageProvider = stringValue(value.get("storageProvider"));
        String storageKey = stringValue(value.get("storageKey"));
        String filename = stringValue(value.get("filename"));
        String mimeType = stringValue(value.get("mimeType"));
        Long fileSizeBytes = longValue(value.get("fileSizeBytes"));
        if (storageProvider == null || storageKey == null || mimeType == null || fileSizeBytes == null) {
            return Optional.empty();
        }
        return Optional.of(new ChartSearchAnalysisImageReference(
            storageProvider,
            storageKey,
            filename == null ? fallbackFilename : filename,
            mimeType,
            fileSizeBytes
        ));
    }

    StoredChatAttachmentContent load(ChatAttachmentStorage attachmentStorage) {
        return attachmentStorage.load(storageProvider, storageKey, mimeType, fileSizeBytes);
    }

    void delete(ChatAttachmentStorage attachmentStorage) {
        attachmentStorage.delete(storageProvider, storageKey);
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        String string = value.toString();
        return string.isBlank() ? null : string;
    }

    private static Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String string && !string.isBlank()) {
            try {
                return Long.parseLong(string);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
