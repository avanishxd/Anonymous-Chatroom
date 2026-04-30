package chat.anonymous.app.event;

import chat.anonymous.app.dto.ChatMessage;

public record MessageSentEvent(
        String roomId,
        ChatMessage message,
        long timestamp
) {
}
