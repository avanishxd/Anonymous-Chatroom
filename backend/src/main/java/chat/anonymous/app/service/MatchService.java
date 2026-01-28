package chat.anonymous.app.service;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.async.DeferredResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

@Service
public class MatchService {

    private static final Logger logger = LoggerFactory.getLogger(MatchService.class);

    // Queue of users waiting for a match, grouped by interest
    private final Map<String, Queue<WaitingUser>> waitingQueues = new ConcurrentHashMap<>();

    // Set of fingerprints that are currently in queue OR in an active session
    // This prevents the same device from opening multiple tabs
    private final Set<String> activeFingerprints = ConcurrentHashMap.newKeySet();

    // Map of fingerprint -> sessionId for active chat sessions
    private final Map<String, String> activeSessions = new ConcurrentHashMap<>();

    private static class WaitingUser {
        final String fingerprint;
        final String interest;
        final DeferredResult<MatchResponse> result;

        public WaitingUser(String fingerprint, String interest, DeferredResult<MatchResponse> result) {
            this.fingerprint = fingerprint;
            this.interest = interest;
            this.result = result;
        }
    }

    public void findMatch(MatchRequest request, DeferredResult<MatchResponse> deferredResult) {
        String interest = request.getInterest();
        String fingerprint = request.getFingerprint();

        logger.info("Match request received - Interest: {}, Fingerprint: {}", interest,
                fingerprint.substring(0, 8) + "...");

        // CRITICAL: Check if this device is already active (in queue or in a session)
        if (activeFingerprints.contains(fingerprint)) {
            logger.warn("BLOCKED: Device {} already has an active session or is in queue",
                    fingerprint.substring(0, 8) + "...");
            deferredResult.setResult(new MatchResponse(false, null,
                    "BLOCKED: You already have an active session. Please close other tabs or leave the current chat."));
            return;
        }

        // Mark this fingerprint as active
        activeFingerprints.add(fingerprint);
        logger.info("[SESSION] Fingerprint {} registered as ACTIVE", fingerprint.substring(0, 8));

        // Get or create the queue for this interest
        Queue<WaitingUser> queue = waitingQueues.computeIfAbsent(interest, k -> new ConcurrentLinkedQueue<>());

        // Try to find a match from the queue
        WaitingUser matchedUser = null;
        while ((matchedUser = queue.poll()) != null) {
            // Skip expired or already completed requests
            if (matchedUser.result.isSetOrExpired()) {
                logger.debug("[QUEUE] Skipping expired user: {}", matchedUser.fingerprint.substring(0, 8));
                activeFingerprints.remove(matchedUser.fingerprint);
                continue;
            }
            // Skip if somehow same fingerprint (shouldn't happen with our check above)
            if (matchedUser.fingerprint.equals(fingerprint)) {
                logger.warn("[QUEUE] Self-match attempt detected for {}", fingerprint.substring(0, 8));
                continue;
            }
            // Found a valid match
            break;
        }

        if (matchedUser != null) {
            // MATCH FOUND!
            String roomId = UUID.randomUUID().toString();
            logger.info("[MATCH] SUCCESS! Room: {} | Partners: {} <-> {}",
                    roomId,
                    fingerprint.substring(0, 8),
                    matchedUser.fingerprint.substring(0, 8));

            MatchResponse response = new MatchResponse(true, roomId, "Match found! Connecting...");

            // Record both users as being in this session
            activeSessions.put(fingerprint, roomId);
            activeSessions.put(matchedUser.fingerprint, roomId);

            // Complete both requests
            matchedUser.result.setResult(response);
            deferredResult.setResult(response);

        } else {
            // NO MATCH YET - Add to queue and wait
            logger.info("[QUEUE] No match for {} in {}, waiting 30s...",
                    fingerprint.substring(0, 8), interest);

            WaitingUser waitingUser = new WaitingUser(fingerprint, interest, deferredResult);
            queue.add(waitingUser);

            // Handle timeout - release the fingerprint
            deferredResult.onTimeout(() -> {
                logger.info("[TIMEOUT] Device {} released from queue", fingerprint.substring(0, 8));
                queue.remove(waitingUser);
                activeFingerprints.remove(fingerprint);
                deferredResult.setResult(new MatchResponse(false, null, "No match found. Please try again."));
            });

            // Handle completion/cancellation - cleanup
            deferredResult.onCompletion(() -> {
                queue.remove(waitingUser);
            });
        }
    }

    /**
     * Called when a user leaves a chat session.
     * Releases their fingerprint so they can start a new session.
     */
    public void leaveSession(String fingerprint) {
        logger.info("User leaving session: {}", fingerprint.substring(0, 8) + "...");
        activeSessions.remove(fingerprint);
        activeFingerprints.remove(fingerprint);
    }

    /**
     * Check if a fingerprint is currently active
     */
    public boolean isActive(String fingerprint) {
        return activeFingerprints.contains(fingerprint);
    }

    /**
     * Get the current session ID for a fingerprint
     */
    public String getSessionId(String fingerprint) {
        return activeSessions.get(fingerprint);
    }
}
