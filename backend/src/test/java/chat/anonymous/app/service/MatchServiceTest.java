package chat.anonymous.app.service;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MatchServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private RedisMessageListenerContainer redisMessageListenerContainer;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private ReputationEngineService reputationEngineService;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private ListOperations<String, String> listOperations;
    @Mock
    private SetOperations<String, String> setOperations;

    private MatchService matchService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final Map<String, String> values = new HashMap<>();
    private final Set<String> existingKeys = new HashSet<>();
    private final ArrayDeque<String> rightPopQueue = new ArrayDeque<>();

    @BeforeEach
    void setUp() {
        matchService = new MatchService();
        ReflectionTestUtils.setField(matchService, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(matchService, "objectMapper", objectMapper);
        ReflectionTestUtils.setField(matchService, "redisMessageListenerContainer", redisMessageListenerContainer);
        ReflectionTestUtils.setField(matchService, "eventPublisher", eventPublisher);
        ReflectionTestUtils.setField(matchService, "reputationEngineService", reputationEngineService);
        ReflectionTestUtils.setField(matchService, "messagingTemplate", messagingTemplate);
        ReflectionTestUtils.setField(matchService, "sessionTimeoutMinutes", 30L);

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);

        when(valueOperations.get(anyString())).thenAnswer(invocation -> values.get(invocation.getArgument(0)));
        when(redisTemplate.hasKey(anyString())).thenAnswer(invocation -> existingKeys.contains(invocation.getArgument(0)));
        when(listOperations.rightPop(anyString())).thenAnswer(invocation -> rightPopQueue.pollFirst());
        when(listOperations.size(anyString())).thenReturn(2L);
        when(setOperations.add(anyString(), anyString())).thenReturn(1L);

        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            String value = invocation.getArgument(1);
            values.put(key, value);
            existingKeys.add(key);
            return null;
        }).when(valueOperations).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));

        when(valueOperations.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(invocation -> {
                    String key = invocation.getArgument(0);
                    String value = invocation.getArgument(1);
                    if (existingKeys.contains(key)) {
                        return false;
                    }
                    existingKeys.add(key);
                    values.put(key, value);
                    return true;
                });
    }

    @Test
    void findMatch_skipsDuplicateWaitingUser() {
        MatchRequest request = new MatchRequest();
        request.setFingerprint("dup-user");
        request.setInterest("general");
        DeferredResult<MatchResponse> deferred = new DeferredResult<>();

        values.put("user:state:dup-user", "WAITING");

        matchService.findMatch(request, deferred);

        MatchResponse response = (MatchResponse) deferred.getResult();
        assertEquals("Already waiting for match.", response.getMessage());
        verify(listOperations, never()).leftPush(anyString(), anyString());
    }

    @Test
    void matchUsersFromQueue_requeuesWhenOnlySelfCandidatesPopped() throws Exception {
        seedWaiting("u1");
        String queueKey = "queue:interest:general";
        String user1Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u1", 50, System.currentTimeMillis()));

        rightPopQueue.add(user1Json);

        ReflectionTestUtils.invokeMethod(matchService, "matchUsersFromQueue", queueKey, user1Json);

        verify(listOperations).rightPush(queueKey, user1Json);
        verify(listOperations).rightPush(queueKey, user1Json);
    }

    @Test
    void matchUsersFromQueue_selectsClosestTrustScoreCandidate() throws Exception {
        seedWaiting("u1");
        seedWaiting("u2");
        seedWaiting("u3");
        String queueKey = "queue:interest:general";

        String user1Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u1", 60, System.currentTimeMillis()));
        String user2Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u2", 30, System.currentTimeMillis()));
        String user3Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u3", 58, System.currentTimeMillis()));
        rightPopQueue.add(user2Json);
        rightPopQueue.add(user3Json);

        ReflectionTestUtils.invokeMethod(matchService, "matchUsersFromQueue", queueKey, user1Json);

        String matchedRoomForU1 = values.get("active:room:u1");
        String matchedRoomForU3 = values.get("active:room:u3");
        assertTrue(matchedRoomForU1 != null && matchedRoomForU1.equals(matchedRoomForU3));
        verify(listOperations).rightPush(queueKey, user2Json);
    }

    @Test
    void matchUsersFromQueue_requeuesAllWhenLockAcquisitionFails() throws Exception {
        seedWaiting("u1");
        seedWaiting("u2");
        existingKeys.add("lock:user:u1");
        String queueKey = "queue:interest:general";

        String user1Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u1", 50, System.currentTimeMillis()));
        String user2Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u2", 49, System.currentTimeMillis()));
        rightPopQueue.add(user2Json);

        ReflectionTestUtils.invokeMethod(matchService, "matchUsersFromQueue", queueKey, user1Json);

        verify(listOperations).rightPush(queueKey, user1Json);
        verify(listOperations).rightPush(queueKey, user2Json);
        assertEquals("WAITING", values.get("user:state:u1"));
        assertEquals("WAITING", values.get("user:state:u2"));
    }

    @Test
    void matchUsersFromQueue_requeuesAndResetsStateOnPublishError() throws Exception {
        seedWaiting("u1");
        seedWaiting("u2");
        String queueKey = "queue:interest:general";
        String user1Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u1", 50, System.currentTimeMillis()));
        String user2Json = objectMapper.writeValueAsString(new MatchService.QueueEntry("u2", 55, System.currentTimeMillis()));
        rightPopQueue.add(user2Json);
        when(redisTemplate.convertAndSend(anyString(), anyString())).thenThrow(new RuntimeException("publish failed"));

        ReflectionTestUtils.invokeMethod(matchService, "matchUsersFromQueue", queueKey, user1Json);

        verify(listOperations).rightPush(queueKey, user1Json);
        verify(listOperations).rightPush(queueKey, user2Json);
        assertEquals("WAITING", values.get("user:state:u1"));
        assertEquals("WAITING", values.get("user:state:u2"));
    }

    private void seedWaiting(String fingerprint) {
        values.put("user:state:" + fingerprint, "WAITING");
        values.put("presence:" + fingerprint, "pending");
        values.put("session:active:" + fingerprint, "1");
        existingKeys.add("session:active:" + fingerprint);
    }
}
