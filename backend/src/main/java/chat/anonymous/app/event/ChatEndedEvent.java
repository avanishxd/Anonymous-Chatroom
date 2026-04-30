package chat.anonymous.app.event;

public record ChatEndedEvent(
        String roomId,
        String fingerprintHash,
        String reason,
        long timestamp
) {
}
