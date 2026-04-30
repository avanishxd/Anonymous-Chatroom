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
@Document(collection = "analytics_events")
public class AnalyticsEventDocument {
    @Id
    private String id;
    private String eventType;
    private String roomId;
    private String fingerprintHash;
    private String metadata;
    private long createdAt;
}
