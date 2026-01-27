package chat.anonymous.app.service;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

@Service
public class MatchService {

    private final Map<String, Queue<WaitingUser>> waitingQueue = new ConcurrentHashMap<>();

    private static class WaitingUser {
        String fingerprint;
        DeferredResult<MatchResponse> result;

        public WaitingUser(String fingerprint, DeferredResult<MatchResponse> result) {
            this.fingerprint = fingerprint;
            this.result = result;
        }
    }

    public void findMatch(MatchRequest request, DeferredResult<MatchResponse> deferredResult) {
        String interest = request.getInterest();
        String fingerprint = request.getFingerprint();

        Queue<WaitingUser> queue = waitingQueue.computeIfAbsent(interest, k -> new ConcurrentLinkedQueue<>());

        WaitingUser match = null;
        while ((match = queue.poll()) != null) {
            if (match.result.isSetOrExpired()) {
                continue;
            }
            if (match.fingerprint.equals(fingerprint)) {
                continue; // Skip matching with self
            }
            break;
        }

        if (match != null) {
            // Generate Room ID
            String roomId = UUID.randomUUID().toString();
            MatchResponse response = new MatchResponse(true, roomId, "Match found!");

            // Complete the other waiting user
            match.result.setResult(response);
            
            // Complete the current user
            deferredResult.setResult(response);
        } else {
            // Add to queue
            WaitingUser user = new WaitingUser(fingerprint, deferredResult);
            queue.add(user);

            // Handle Timeout
            deferredResult.onTimeout(() -> {
                queue.remove(user);
                deferredResult.setResult(new MatchResponse(false, null, "No match found within timeout"));
            });

            // Handle Completion/Cancellation
            deferredResult.onCompletion(() -> {
               queue.remove(user);
            });
        }
    }
}
