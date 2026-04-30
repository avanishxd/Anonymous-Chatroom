package chat.anonymous.app.mongo.document;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "audit_logs")
public class AuditLogDocument {
    @Id
    private String id;
    private String eventType;
    private String roomId;
    private String actorFingerprint;
    private String targetFingerprint;
    private String details;
    private long createdAt;
}
