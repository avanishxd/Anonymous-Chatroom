package chat.anonymous.app.listener;

import chat.anonymous.app.event.ChatEndedEvent;
import chat.anonymous.app.event.MessageSentEvent;
import chat.anonymous.app.event.RapidDisconnectEvent;
import chat.anonymous.app.event.ToxicMessageEvent;
import chat.anonymous.app.event.UserReportedEvent;
import chat.anonymous.app.service.MongoObservabilityService;
import chat.anonymous.app.service.ReputationEngineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class ReputationEngineEventListener {

    private static final Logger log = LoggerFactory.getLogger(ReputationEngineEventListener.class);

    private final ReputationEngineService reputationEngineService;
    private final MongoObservabilityService mongoObservabilityService;

    public ReputationEngineEventListener(ReputationEngineService reputationEngineService,
                                         MongoObservabilityService mongoObservabilityService) {
        this.reputationEngineService = reputationEngineService;
        this.mongoObservabilityService = mongoObservabilityService;
    }

    @EventListener
    public void onMessageSent(MessageSentEvent event) {
        if (event.message() != null) {
            reputationEngineService.onMessageSent(event.message().getSender());
        }
    }

    @EventListener
    public void onToxicMessage(ToxicMessageEvent event) {
        // Toxic event is consumed for event-driven hooks; trust mutation is applied from AI-result pipeline.
    }

    @EventListener
    public void onUserReported(UserReportedEvent event) {
        reputationEngineService.applyReportPenalty(event.reportedFingerprint());
        mongoObservabilityService.saveAbuseReport(
                event.roomId(),
                event.reporterFingerprint(),
                event.reportedFingerprint(),
                event.reason());
    }

    @EventListener
    public void onChatEnded(ChatEndedEvent event) {
        if ("session_completed".equalsIgnoreCase(event.reason()) || "user_left".equalsIgnoreCase(event.reason())) {
            reputationEngineService.applySessionCompleted(event.fingerprintHash());

            // Good behavior recovery: +1 trust if user completed session with zero toxic messages.
            if (event.roomId() != null && event.fingerprintHash() != null
                    && !reputationEngineService.hasSessionToxicMessages(event.roomId(), event.fingerprintHash())) {
                reputationEngineService.applyGoodBehavior(event.fingerprintHash());
                log.info("[REPUTATION] Good behavior bonus applied for {} in room {}",
                        event.fingerprintHash(), event.roomId());
            }
        }
    }

    @EventListener
    public void onRapidDisconnect(RapidDisconnectEvent event) {
        reputationEngineService.applyRapidDisconnect(event.fingerprintHash());
        long count = reputationEngineService.getRapidDisconnectCount(event.fingerprintHash());
        log.warn("[REPUTATION] Rapid disconnect #{} for {} in room {}",
                count, event.fingerprintHash(), event.roomId());
    }
}
