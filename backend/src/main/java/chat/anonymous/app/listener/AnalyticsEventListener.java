package chat.anonymous.app.listener;

import chat.anonymous.app.event.ChatEndedEvent;
import chat.anonymous.app.event.MessageSentEvent;
import chat.anonymous.app.event.ToxicMessageEvent;
import chat.anonymous.app.event.UserConnectedEvent;
import chat.anonymous.app.event.UserReportedEvent;
import chat.anonymous.app.service.AdminService;
import chat.anonymous.app.service.MongoObservabilityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class AnalyticsEventListener {

    private static final Logger logger = LoggerFactory.getLogger(AnalyticsEventListener.class);

    private final AtomicLong userConnectedCount = new AtomicLong(0);
    private final AtomicLong messageSentCount = new AtomicLong(0);
    private final AtomicLong chatEndedCount = new AtomicLong(0);
    private final AtomicLong userReportedCount = new AtomicLong(0);
    private final AtomicLong toxicMessageCount = new AtomicLong(0);
    private final MongoObservabilityService mongoObservabilityService;
    private final AdminService adminService;

    public AnalyticsEventListener(MongoObservabilityService mongoObservabilityService,
                                  AdminService adminService) {
        this.mongoObservabilityService = mongoObservabilityService;
        this.adminService = adminService;
    }

    @EventListener
    public void onUserConnected(UserConnectedEvent event) {
        long connected = userConnectedCount.incrementAndGet();
        adminService.recordMatchSuccess();
        logCounters(connected, null, null, null, null);
        mongoObservabilityService.saveAnalyticsEvent(
                "user_connected",
                event.roomId(),
                event.fingerprintHash(),
                "connectedCount=" + connected);
    }

    @EventListener
    public void onMessageSent(MessageSentEvent event) {
        long messages = messageSentCount.incrementAndGet();
        adminService.recordMessage();
        logCounters(null, messages, null, null, null);
        mongoObservabilityService.saveAnalyticsEvent(
                "message_sent",
                event.roomId(),
                event.message() != null ? event.message().getSender() : null,
                "messageCount=" + messages);
    }

    @EventListener
    public void onChatEnded(ChatEndedEvent event) {
        long ended = chatEndedCount.incrementAndGet();
        logCounters(null, null, ended, null, null);
        mongoObservabilityService.saveAnalyticsEvent(
                "chat_ended",
                event.roomId(),
                event.fingerprintHash(),
                "chatEndedCount=" + ended + ",reason=" + event.reason());
    }

    @EventListener
    public void onUserReported(UserReportedEvent event) {
        long reported = userReportedCount.incrementAndGet();
        logCounters(null, null, null, reported, null);
        mongoObservabilityService.saveAnalyticsEvent(
                "user_reported",
                event.roomId(),
                event.reportedFingerprint(),
                "reportedCount=" + reported);
    }

    @EventListener
    public void onToxicMessage(ToxicMessageEvent event) {
        long toxic = toxicMessageCount.incrementAndGet();
        adminService.recordToxicMessage();
        logCounters(null, null, null, null, toxic);
        mongoObservabilityService.saveAnalyticsEvent(
                "toxic_message",
                event.roomId(),
                event.senderFingerprint(),
                "toxicCount=" + toxic + ",score=" + event.toxicityScore());
    }

    private void logCounters(Long connected, Long messages, Long ended, Long reported, Long toxic) {
        logger.debug("[ANALYTICS] counters connected={} messages={} ended={} reported={} toxic={}",
                connected != null ? connected : userConnectedCount.get(),
                messages != null ? messages : messageSentCount.get(),
                ended != null ? ended : chatEndedCount.get(),
                reported != null ? reported : userReportedCount.get(),
                toxic != null ? toxic : toxicMessageCount.get());
    }
}
