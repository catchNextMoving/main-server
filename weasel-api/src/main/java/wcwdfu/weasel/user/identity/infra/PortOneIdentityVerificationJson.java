package wcwdfu.weasel.user.identity.infra;

import com.fasterxml.jackson.databind.JsonNode;

public final class PortOneIdentityVerificationJson {

    private PortOneIdentityVerificationJson() {
    }

    public static String requiredTextValue(JsonNode node, String fieldName) {
        String value = textValue(node, fieldName);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("PortOne verification response does not contain " + fieldName + ".");
        }
        return value;
    }

    public static String textValue(JsonNode node, String fieldName) {
        if (node == null) {
            return null;
        }
        JsonNode direct = node.get(fieldName);
        if (direct != null && direct.isTextual()) {
            return direct.asText();
        }
        for (JsonNode child : node) {
            String found = textValue(child, fieldName);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
