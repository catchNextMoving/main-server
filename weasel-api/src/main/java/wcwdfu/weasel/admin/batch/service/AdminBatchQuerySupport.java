package wcwdfu.weasel.admin.batch.service;

import java.util.Locale;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination;

final class AdminBatchQuerySupport {

    private AdminBatchQuerySupport() {
    }

    static PageRequest pageRequest(int page, int size) {
        if (page < 1) throw invalidRequest("page는 1 이상이어야 합니다.");
        if (size < 1 || size > 100) throw invalidRequest("size는 1 이상 100 이하여야 합니다.");
        return PageRequest.of(page - 1, size);
    }

    static Pagination pagination(Page<?> page, int requestedPage, int requestedSize) {
        return new Pagination(requestedPage, requestedSize, page.getTotalElements(), page.getTotalPages());
    }

    static String requiredLowercase(String name, String value) {
        String normalized = normalized(value);
        if (normalized == null) throw invalidRequest(name + "는 비어 있을 수 없습니다.");
        return normalized.toLowerCase(Locale.ROOT);
    }

    static String requiredUppercase(String name, String value) {
        String normalized = normalized(value);
        if (normalized == null) throw invalidRequest(name + "는 비어 있을 수 없습니다.");
        return normalized.toUpperCase(Locale.ROOT);
    }

    static String normalized(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static String normalizedOrEmpty(String value) {
        String normalized = normalized(value);
        return normalized == null ? "" : normalized;
    }

    static AdminBatchApiException invalidRequest(String message) {
        return new AdminBatchApiException(
            HttpStatus.BAD_REQUEST,
            "ADMIN_BATCH_INVALID_REQUEST",
            message
        );
    }
}
