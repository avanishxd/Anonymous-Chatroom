package chat.anonymous.app.listener;

import chat.anonymous.app.dto.ChatMessage;
import chat.anonymous.app.dto.ModerationAction;
import chat.anonymous.app.dto.ReputationAnalyzeResponse;
import chat.anonymous.app.dto.ReputationEventPayload;
import chat.anonymous.app.event.MessageSentEvent;
import chat.anonymous.app.event.ToxicMessageEvent;
import chat.anonymous.app.service.ChatService;
import chat.anonymous.app.service.ReputationEngineService;
import chat.anonymous.app.service.ReputationIntegrationClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
public class ReputationEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReputationEventListener.class);

    private final ReputationIntegrationClient reputationIntegrationClient;
    private final ChatService chatService;
    private final ReputationEngineService reputationEngineService;
    private final SimpMessagingTemplate messagingTemplate;
    private final ApplicationEventPublisher eventPublisher;

    @Value("${app.reputation.toxic-threshold:0.8}")
    private double toxicThreshold;

    public ReputationEventListener(ReputationIntegrationClient reputationIntegrationClient,
                                   ChatService chatService,
                                   ReputationEngineService reputationEngineService,
                                   SimpMessagingTemplate messagingTemplate,
                                   ApplicationEventPublisher eventPublisher) {
        this.reputationIntegrationClient = reputationIntegrationClient;
        this.chatService = chatService;
        this.reputationEngineService = reputationEngineService;
        this.messagingTemplate = messagingTemplate;
        this.eventPublisher = eventPublisher;
    }

    @Async("taskExecutor")
    @EventListener
    public void onMessageSent(MessageSentEvent event) {
        ChatMessage message = event.message();
        if (message == null || message.getType() != ChatMessage.MessageType.CHAT) {
            return;
        }

        List<String> context = chatService.getRecentContextMessages(event.roomId(), message.getId(), 2);
        Optional<ReputationAnalyzeResponse> analysis =
                reputationIntegrationClient.analyze(
                        event.roomId(),
                        message.getSender(),
                        message.getContent(),
                        message.getId(),
                        context);

        // ── FAIL-SAFE: If AI service fails, treat as neutral. Do NOT penalize. ──
        boolean aiAvailable = analysis.isPresent();
        ReputationAnalyzeResponse result = analysis.orElseGet(() -> new ReputationAnalyzeResponse(
                0.0,
                "neutral",
                "neutral",
                0.0,
                List.of("none")));

        // Broadcast reputation payload to room.
        ReputationEventPayload payload = new ReputationEventPayload(
                message.getId(),
                event.roomId(),
                message.getSender(),
                result.toxicityScore(),
                result.sentiment(),
                result.intent(),
                result.confidence(),
                result.flags()
        );
        messagingTemplate.convertAndSend("/topic/room/" + event.roomId() + "/reputation", payload);

        // Only mutate trust when AI result is available; missing AI = neutral / no-op.
        if (aiAvailable) {
            reputationEngineService.applyAiBehaviorScore(message.getSender(), result.toxicityScore());
        }

        // ── ABUSE ACTIONS ──

        // 1. Emit ToxicMessageEvent for downstream listeners.
        if (result.toxicityScore() > toxicThreshold) {
            eventPublisher.publishEvent(new ToxicMessageEvent(
                    event.roomId(),
                    message.getSender(),
                    message.getId(),
                    message.getContent(),
                    result.toxicityScore(),
                    result.intent(),
                    System.currentTimeMillis()));
        }

        // 2. Warning: if toxicity > 0.7, send warning to user.
        if (result.toxicityScore() > 0.7d) {
            sendModerationAction(event.roomId(), message.getSender(), "WARNING",
                    "Your message was flagged as potentially harmful. Repeated violations will affect your trust score.", 0);
        }

        // 3. Session toxic tracking + mute after 3 toxic messages.
        if (result.toxicityScore() > 0.5d) {
            int sessionToxicCount = reputationEngineService.incrementSessionToxicCount(
                    event.roomId(), message.getSender());
            if (sessionToxicCount >= reputationEngineService.getToxicMuteThreshold()) {
                reputationEngineService.muteUser(message.getSender());
                sendModerationAction(event.roomId(), message.getSender(), "MUTE",
                        "You have been muted for 10 seconds due to repeated toxic messages.", 10);
                log.warn("[MODERATION] Muted user {} in room {} after {} toxic messages",
                        message.getSender(), event.roomId(), sessionToxicCount);
            }
        }

        // 4. Disconnect: if trustScore < 10 after penalty.
        if (reputationEngineService.shouldDisconnect(message.getSender())) {
            sendModerationAction(event.roomId(), message.getSender(), "DISCONNECT",
                    "You have been disconnected due to extremely low trust score.", 0);
            log.warn("[MODERATION] Disconnecting user {} from room {} — trustScore below threshold",
                    message.getSender(), event.roomId());
        }
    }

    private void sendModerationAction(String roomId, String fingerprint, String type, String msg, int duration) {
        ModerationAction action = new ModerationAction(type, roomId, fingerprint, msg, duration);
        messagingTemplate.convertAndSend("/topic/room/" + roomId + "/moderation", action);
    }
}
