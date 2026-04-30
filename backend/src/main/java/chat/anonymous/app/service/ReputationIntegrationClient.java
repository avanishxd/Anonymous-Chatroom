package chat.anonymous.app.service;

import chat.anonymous.app.dto.ReputationAnalyzeRequest;
import chat.anonymous.app.dto.ReputationAnalyzeResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Optional;

@Service
public class ReputationIntegrationClient {

    private static final Logger log = LoggerFactory.getLogger(ReputationIntegrationClient.class);

    private final RestClient restClient;

    @Value("${app.reputation.enabled}")
    private boolean enabled;

    @Value("${app.reputation.path-analyze}")
    private String analyzePath;

    @Value("${app.reputation.internal-api-key}")
    private String internalApiKey;

    public ReputationIntegrationClient(@Qualifier("reputationRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    public Optional<ReputationAnalyzeResponse> analyze(
            String sessionId,
            String fingerprintHash,
            String message,
            String messageId,
            List<String> context) {
        if (!enabled
                || !StringUtils.hasText(sessionId)
                || !StringUtils.hasText(fingerprintHash)
                || !StringUtils.hasText(message)
                || !StringUtils.hasText(messageId)) {
            return Optional.empty();
        }
        try {
            ReputationAnalyzeResponse response = restClient.post()
                    .uri(analyzePath)
                    .headers(headers -> {
                        if (StringUtils.hasText(internalApiKey)) {
                            headers.add("X-Internal-Api-Key", internalApiKey);
                        }
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ReputationAnalyzeRequest(
                            sessionId,
                            fingerprintHash,
                            message.strip(),
                            context != null ? context : List.of(),
                            messageId))
                    .retrieve()
                    .body(ReputationAnalyzeResponse.class);
            return Optional.ofNullable(response);
        } catch (RestClientException ex) {
            log.warn("Reputation service request failed: {}", ex.toString());
            return Optional.empty();
        }
    }
}
