package wcwdfu.weasel.payment.infra;

import com.fasterxml.jackson.databind.JsonNode;

public final class PortOneJson {

    private PortOneJson() {
    }

    public static JsonNode findNode(JsonNode node, String fieldName) {
        if (node == null) {
            return null;
        }
        JsonNode direct = node.get(fieldName);
        if (direct != null) {
            return direct;
        }
        for (JsonNode child : node) {
            JsonNode found = findNode(child, fieldName);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    public static String firstText(JsonNode root, String... fieldNames) {
        for (String fieldName : fieldNames) {
            JsonNode direct = root.get(fieldName);
            if (direct != null && direct.isTextual()) {
                return direct.asText();
            }
        }
        for (String fieldName : fieldNames) {
            String found = textValue(root, fieldName, null);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    public static String textValue(JsonNode node, String fieldName, String defaultValue) {
        JsonNode found = findNode(node, fieldName);
        if (found != null && found.isTextual()) {
            return found.asText();
        }
        return defaultValue;
    }
}
