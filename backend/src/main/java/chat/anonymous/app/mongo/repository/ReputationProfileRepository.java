package chat.anonymous.app.mongo.repository;

import chat.anonymous.app.mongo.document.ReputationProfile;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ReputationProfileRepository extends MongoRepository<ReputationProfile, String> {
}
