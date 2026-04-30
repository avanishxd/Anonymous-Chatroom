package chat.anonymous.app.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record ReputationEventPayload(
        @JsonProperty("messageId") String messageId,
        @JsonProperty("roomId") String roomId,
        @JsonProperty("sender") String sender,
        @JsonProperty("toxicity_score") double toxicityScore,
        @JsonProperty("sentiment") String sentiment,
        @JsonProperty("intent") String intent,
        @JsonProperty("confidence") double confidence,
        @JsonProperty("flags") List<String> flags
) {}
