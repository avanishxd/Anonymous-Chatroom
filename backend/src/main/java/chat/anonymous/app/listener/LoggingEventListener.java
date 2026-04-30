package chat.anonymous.app.listener;

import chat.anonymous.app.event.ChatEndedEvent;
import chat.anonymous.app.event.MessageSentEvent;
import chat.anonymous.app.event.RapidDisconnectEvent;
import chat.anonymous.app.event.ToxicMessageEvent;
import chat.anonymous.app.event.UserConnectedEvent;
import chat.anonymous.app.event.UserReportedEvent;
import chat.anonymous.app.service.MongoObservabilityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class LoggingEventListener {

    private static final Logger logger = LoggerFactory.getLogger(LoggingEventListener.class);
    private final MongoObservabilityService mongoObservabilityService;

    public LoggingEventListener(MongoObservabilityService mongoObservabilityService) {
        this.mongoObservabilityService = mongoObservabilityService;
    }

    @EventListener
    public void onUserConnected(UserConnectedEvent event) {
        logger.info("[EVENT] user_connected room={} fingerprint={}", event.roomId(), event.fingerprintHash());
        mongoObservabilityService.saveAuditLog(
                "user_connected",
                event.roomId(),
                event.fingerprintHash(),
                null,
                "User connected to room");
    }

    @EventListener
    public void onMessageSent(MessageSentEvent event) {
        logger.info("[EVENT] message_sent room={} messageId={} sender={}",
                event.roomId(),
                event.message() != null ? event.message().getId() : "unknown",
                event.message() != null ? event.message().getSender() : "unknown");
        mongoObservabilityService.saveAuditLog(
                "message_sent",
                event.roomId(),
                event.message() != null ? event.message().getSender() : null,
                null,
                event.message() != null ? "messageId=" + event.message().getId() : "message sent");
    }

    @EventListener
    public void onChatEnded(ChatEndedEvent event) {
        logger.info("[EVENT] chat_ended room={} by={} reason={}",
                event.roomId(),
                event.fingerprintHash(),
                event.reason());
        mongoObservabilityService.saveAuditLog(
                "chat_ended",
                event.roomId(),
                event.fingerprintHash(),
                null,
                "reason=" + event.reason());
    }

    @EventListener
    public void onUserReported(UserReportedEvent event) {
        logger.warn("[EVENT] user_reported room={} reporter={} reported={} reason={}",
                event.roomId(),
                event.reporterFingerprint(),
                event.reportedFingerprint(),
                event.reason());
        mongoObservabilityService.saveAuditLog(
                "user_reported",
                event.roomId(),
                event.reporterFingerprint(),
                event.reportedFingerprint(),
                event.reason());
    }

    @EventListener
    public void onToxicMessage(ToxicMessageEvent event) {
        logger.warn("[EVENT] toxic_message room={} sender={} messageId={} toxicityScore={} intent={}",
                event.roomId(),
                event.senderFingerprint(),
                event.messageId(),
                event.toxicityScore(),
                event.intent());
        mongoObservabilityService.saveAuditLog(
                "toxic_message",
                event.roomId(),
                event.senderFingerprint(),
                null,
                "messageId=" + event.messageId() + ", score=" + event.toxicityScore() + ", intent=" + event.intent());
    }

    @EventListener
    public void onRapidDisconnect(RapidDisconnectEvent event) {
        long elapsed = event.disconnectedAt() - event.connectedAt();
        logger.warn("[EVENT] rapid_disconnect room={} fingerprint={} elapsed={}ms",
                event.roomId(),
                event.fingerprintHash(),
                elapsed);
        mongoObservabilityService.saveAuditLog(
                "rapid_disconnect",
                event.roomId(),
                event.fingerprintHash(),
                null,
                "elapsedMs=" + elapsed);
    }
}
