package chat.anonymous.app.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ReputationAnalyzeRequest(
        @JsonProperty("sessionId") String sessionId,
        @JsonProperty("fingerprintHash") String fingerprintHash,
        @JsonProperty("message") String message,
        @JsonProperty("context") List<String> context,
        @JsonProperty("messageId") String messageId
) {}
