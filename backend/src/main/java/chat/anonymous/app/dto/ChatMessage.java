package chat.anonymous.app.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class ChatMessage {
    /** Server-assigned id for CHAT messages (used to attach reputation updates). */
    private String id;
    private MessageType type;
    private String content;
    private String sender;
    private String senderName;
    private String roomId;
    private long timestamp;
    /** Filled asynchronously in clients when behavior-analysis events arrive. */
    private Double toxicityScore;
    private String sentiment;
    private String intent;
    private Double confidence;
    private java.util.List<String> flags;

    public enum MessageType {
        CHAT,
        JOIN,
        LEAVE,
        PARTNER_LEFT
    }
}
