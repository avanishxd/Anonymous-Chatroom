package chat.anonymous.app.event;

public record UserConnectedEvent(
        String roomId,
        String fingerprintHash,
        long timestamp
) {
}
