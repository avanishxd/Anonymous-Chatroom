package chat.anonymous.app.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record ModerationAction(
        @JsonProperty("type") String type,
        @JsonProperty("roomId") String roomId,
        @JsonProperty("targetFingerprint") String targetFingerprint,
        @JsonProperty("message") String message,
        @JsonProperty("durationSeconds") int durationSeconds
) {}
