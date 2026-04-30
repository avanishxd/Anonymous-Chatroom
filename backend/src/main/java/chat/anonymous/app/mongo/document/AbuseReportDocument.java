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
@Document(collection = "abuse_reports")
public class AbuseReportDocument {
    @Id
    private String id;
    private String roomId;
    private String reporterFingerprint;
    private String reportedFingerprint;
    private String reason;
    private String status;
    private long createdAt;
}
