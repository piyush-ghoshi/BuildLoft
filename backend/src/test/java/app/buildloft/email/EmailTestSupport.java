package app.buildloft.email;

import java.util.Map;

/** Small builders shared by the email tests. */
final class EmailTestSupport {

    private EmailTestSupport() {}

    static EmailRequest request(String key, MessageType type, String to) {
        return new EmailRequest(key, type, SystemTestTemplate.ID, to, Map.of("name", "Student"));
    }

    static EmailRequest request(String key, MessageType type, String to, String requesterKey) {
        return new EmailRequest(key, type, SystemTestTemplate.ID, to, Map.of("name", "Student"), requesterKey);
    }
}