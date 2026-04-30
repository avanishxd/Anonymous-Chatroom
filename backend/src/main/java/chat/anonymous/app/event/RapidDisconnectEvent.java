package chat.anonymous.app.event;

public record RapidDisconnectEvent(
        String roomId,
        String fingerprintHash,
        long connectedAt,
        long disconnectedAt
) {
}
