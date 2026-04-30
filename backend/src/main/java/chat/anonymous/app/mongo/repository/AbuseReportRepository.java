package chat.anonymous.app.mongo.repository;

import chat.anonymous.app.mongo.document.AbuseReportDocument;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface AbuseReportRepository extends MongoRepository<AbuseReportDocument, String> {
}
