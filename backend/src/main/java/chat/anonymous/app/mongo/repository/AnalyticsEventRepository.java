package chat.anonymous.app.mongo.repository;

import chat.anonymous.app.mongo.document.AnalyticsEventDocument;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface AnalyticsEventRepository extends MongoRepository<AnalyticsEventDocument, String> {
}
