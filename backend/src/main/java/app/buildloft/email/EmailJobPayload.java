package app.buildloft.email;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The send job carries only the message id, never an address or a parameter. */
final class EmailJobPayload {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private EmailJobPayload() {}

    static String of(long messageId) {
        return "{\"messageId\":" + messageId + "}";
    }

    static long messageId(String payloadJson) {
        JsonNode node = JSON.readTree(payloadJson);
        if (node == null || !node.has("messageId") || !node.get("messageId").canConvertToLong()) {
            throw new IllegalArgumentException("email job payload has no messageId");
        }
        return node.get("messageId").asLong();
    }
}