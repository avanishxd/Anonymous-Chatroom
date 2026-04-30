package chat.anonymous.app.service;

import chat.anonymous.app.mongo.document.AbuseReportDocument;
import chat.anonymous.app.mongo.document.AnalyticsEventDocument;
import chat.anonymous.app.mongo.document.AuditLogDocument;
import chat.anonymous.app.mongo.repository.AbuseReportRepository;
import chat.anonymous.app.mongo.repository.AnalyticsEventRepository;
import chat.anonymous.app.mongo.repository.AuditLogRepository;
import org.springframework.stereotype.Service;

@Service
public class MongoObservabilityService {

    private final AuditLogRepository auditLogRepository;
    private final AbuseReportRepository abuseReportRepository;
    private final AnalyticsEventRepository analyticsEventRepository;

    public MongoObservabilityService(
            AuditLogRepository auditLogRepository,
            AbuseReportRepository abuseReportRepository,
            AnalyticsEventRepository analyticsEventRepository) {
        this.auditLogRepository = auditLogRepository;
        this.abuseReportRepository = abuseReportRepository;
        this.analyticsEventRepository = analyticsEventRepository;
    }

    public void saveAuditLog(String eventType, String roomId, String actorFingerprint, String targetFingerprint, String details) {
        auditLogRepository.save(AuditLogDocument.builder()
                .eventType(eventType)
                .roomId(roomId)
                .actorFingerprint(actorFingerprint)
                .targetFingerprint(targetFingerprint)
                .details(details)
                .createdAt(System.currentTimeMillis())
                .build());
    }

    public void saveAbuseReport(String roomId, String reporterFingerprint, String reportedFingerprint, String reason) {
        abuseReportRepository.save(AbuseReportDocument.builder()
                .roomId(roomId)
                .reporterFingerprint(reporterFingerprint)
                .reportedFingerprint(reportedFingerprint)
                .reason(reason)
                .status("open")
                .createdAt(System.currentTimeMillis())
                .build());
    }

    public void saveAnalyticsEvent(String eventType, String roomId, String fingerprintHash, String metadata) {
        analyticsEventRepository.save(AnalyticsEventDocument.builder()
                .eventType(eventType)
                .roomId(roomId)
                .fingerprintHash(fingerprintHash)
                .metadata(metadata)
                .createdAt(System.currentTimeMillis())
                .build());
    }
}
