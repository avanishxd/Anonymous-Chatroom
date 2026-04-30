package chat.anonymous.app.event;

public record UserReportedEvent(
        String roomId,
        String reporterFingerprint,
        String reportedFingerprint,
        String reason,
        long timestamp
) {
}
