package chat.anonymous.app.config;

import chat.anonymous.app.service.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Value("${app.cors.allowed-origins:http://localhost:3000}")
    private String allowedOrigins;

    @Autowired
    private SessionService sessionService;

    @Override
    public void configureMessageBroker(@org.springframework.lang.NonNull MessageBrokerRegistry config) {
        // Enable a simple memory-based message broker with prefix /topic
        config.enableSimpleBroker("/topic");
        // Application destination prefix for messages sent to the server (@MessageMapping)
        config.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(@org.springframework.lang.NonNull StompEndpointRegistry registry) {
        // Register the endpoint that clients will use to connect to the WebSocket server
        // Using SockJS as a fallback for browsers that don't support WebSocket
        String[] patterns = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        if (patterns.length == 0) {
            patterns = new String[] {"http://localhost:3000"};
        }
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns(patterns)
                .withSockJS();
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(@org.springframework.lang.NonNull Message<?> message, @org.springframework.lang.NonNull MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

                if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {
                    List<String> tokenHeader = accessor.getNativeHeader("sessionToken");

                    if (tokenHeader == null || tokenHeader.isEmpty()) {
                        throw new MessageDeliveryException("Missing sessionToken header");
                    }

                    String sessionToken = tokenHeader.get(0) != null ? tokenHeader.get(0).trim() : "";
                    if (sessionToken.isEmpty()) {
                        throw new MessageDeliveryException("Empty session token");
                    }

                    if (!sessionService.isValidSession(sessionToken)) {
                        throw new MessageDeliveryException("Invalid or expired session token");
                    }

                    // Validated: map connection to fingerprint hash only.
                    String fingerprintHash = sessionService.getFingerprintForSession(sessionToken);
                    if (fingerprintHash == null || fingerprintHash.isBlank()) {
                        throw new MessageDeliveryException("Invalid session mapping");
                    }

                    Map<String, Object> sessionAttributes = accessor.getSessionAttributes();
                    if (sessionAttributes == null) {
                        throw new MessageDeliveryException("Missing websocket session context");
                    }
                    sessionAttributes.put("fingerprintHash", fingerprintHash);
                    sessionAttributes.put("sessionToken", sessionToken);
                    accessor.setUser(() -> fingerprintHash);
                }
                return message;
            }
        });
    }
}
