package chat.anonymous.app.event;

public record ToxicMessageEvent(
        String roomId,
        String senderFingerprint,
        String messageId,
        String content,
        double toxicityScore,
        String intent,
        long timestamp
) {
}
