package com.openstreamingtools.backend.twitch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neovisionaries.ws.client.WebSocket;
import com.neovisionaries.ws.client.WebSocketAdapter;
import com.neovisionaries.ws.client.WebSocketFactory;
import com.openstreamingtools.backend.messaging.TwitchChatMessageHandler;
import com.openstreamingtools.backend.messaging.TwitchEventBroadcaster;
import com.openstreamingtools.backend.utils.Utils;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

/**
 * Base class for Twitch WebSocket clients (Bot and Broadcaster)
 * Manages WebSocket connection lifecycle, session management, and event processing
 */
@Slf4j
public abstract class BaseTwitchWebSocketClient extends WebSocketAdapter {

    protected static final String TWITCH_EVENTSUB_URL = "wss://eventsub.wss.twitch.tv/ws";
    protected static final long HEARTBEAT_TIMEOUT_SECONDS = 10;
    protected static final long RECONNECT_DELAY_MS = 5000;
    protected static final int MAX_RECONNECT_ATTEMPTS = 10;
    protected static final long SESSION_WELCOME_TIMEOUT_MS = 30000;
    protected static final int CONNECTION_TIMEOUT_SECONDS = 30;

    protected WebSocket twitchWebSocket;
    protected String sessionId;
    protected ObjectMapper objectMapper;
    protected TwitchEventBroadcaster eventBroadcaster;
    protected TwitchChatMessageHandler chatMessageHandler;
    protected int reconnectAttempts = 0;
    protected boolean isConnecting = false;
    protected boolean shouldReconnect = true;
    protected long connectionStartTime = 0;
    protected final UserType clientType;

    public BaseTwitchWebSocketClient(UserType clientType) {
        this.clientType = clientType;
        this.objectMapper = Utils.objectMapper;
        log.debug("✅ {} WebSocket client initialized", clientType);
    }

    public void setEventBroadcaster(TwitchEventBroadcaster broadcaster) {
        this.eventBroadcaster = broadcaster;
        log.debug("📡 Event broadcaster set for {}", clientType);
    }

    public void setChatMessageHandler(TwitchChatMessageHandler handler) {
        this.chatMessageHandler = handler;
        log.debug("💬 Chat message handler set for {}", clientType);
    }

    /**
     * Check if this client should connect based on token availability
     */
    protected abstract boolean shouldConnect();

    /**
     * Subscribe to events specific to this client type
     */
    protected abstract void subscribeToEvents();

    /**
     * Establish connection to Twitch EventSub WebSocket
     */
    public synchronized void connect() {
        if (!shouldConnect()) {
            log.info("ℹ️ {} client not connecting - token not available or invalid", clientType);
            return;
        }

        if (isConnecting || twitchWebSocket != null) {
            log.debug("{} already connecting or connected", clientType);
            return;
        }

        isConnecting = true;
        try {
            WebSocketFactory factory = new WebSocketFactory()
                    .setConnectionTimeout(CONNECTION_TIMEOUT_SECONDS * 1000);

        twitchWebSocket = factory.createSocket(TWITCH_EVENTSUB_URL)
                .addListener(this)
                .setAutoFlush(true);

        twitchWebSocket.connectAsynchronously();

        isConnecting = false;
        connectionStartTime = System.currentTimeMillis();
        log.debug("{} Twitch EventSub connection initiated", clientType);

        } catch (Exception e) {
            log.error("❌ {} failed to create/connect to Twitch WebSocket: {}", clientType, e.getMessage(), e);
            isConnecting = false;
            if (twitchWebSocket != null) {
                try {
                    twitchWebSocket.disconnect();
                    twitchWebSocket = null;
                } catch (Exception ex) {
                    log.debug("{} error during disconnect on failed connect: {}", clientType, ex.getMessage());
                }
            }
            scheduleReconnect();
        }
    }

    /**
     * Close the WebSocket connection
     */
    public synchronized void disconnect() {
        shouldReconnect = false;
        if (twitchWebSocket != null) {
            try {
                twitchWebSocket.sendClose(1000, clientType + " shutdown");
            } catch (Exception e) {
                log.debug("{} could not send WebSocket close frame: {}", clientType, e.getMessage());
            }
            try {
                twitchWebSocket.disconnect();
                log.info("{} Twitch EventSub WebSocket disconnected", clientType);
            } catch (Exception e) {
                log.warn("⚠️ {} error during disconnect: {}", clientType, e.getMessage());
            }
            twitchWebSocket = null;
            sessionId = null;
        }
    }

    @Override
    public void onConnected(WebSocket websocket, Map<String, List<String>> headers) throws Exception {
        log.info("{} connected to Twitch EventSub", clientType);

        if (eventBroadcaster != null) {
            eventBroadcaster.broadcastConnectionStatus(clientType + "_connected");
        }

        // Schedule session welcome timeout check
        scheduleSessionWelcomeTimeout();
    }

    @Override
    public void onTextMessage(WebSocket websocket, String message) {
        try {
            JsonNode messageNode = objectMapper.readTree(message);
            processMessage(messageNode);

        } catch (Exception e) {
            log.error("❌ {} ERROR processing Twitch text message: {}", clientType, e.getMessage(), e);
        }
    }

    @Override
    public void onBinaryMessage(WebSocket websocket, byte[] payload) {
        try {
            String messageText = new String(payload);
            JsonNode messageNode = objectMapper.readTree(messageText);
            processMessage(messageNode);

        } catch (Exception e) {
            log.error("❌ {} ERROR processing Twitch binary message: {}", clientType, e.getMessage(), e);
        }
    }

    /**
     * Handle errors in WebSocket connection
     */
    public void onError(WebSocket websocket, Throwable cause) {
        log.error("⚠️ {} WebSocket error: {}", clientType, cause.getMessage(), cause);
        if (eventBroadcaster != null) {
            eventBroadcaster.broadcastError(clientType + " WebSocket error: " + cause.getMessage());
        }
        scheduleReconnect();
    }

    /**
     * Process incoming Twitch messages with detailed logging
     */
    private void processMessage(JsonNode message) {
        try {
            JsonNode metadata = message.get("metadata");
            if (metadata == null) {
                log.warn("{} Twitch EventSub message is missing metadata", clientType);
                return;
            }

            String messageType = metadata.get("message_type").asText();
            String messageId = metadata.get("message_id") != null ? metadata.get("message_id").asText() : "unknown";
            log.debug("{} Twitch EventSub message: {} [{}]", clientType, messageType, messageId);

            switch (messageType) {
                case "session_welcome":
                    handleSessionWelcome(message);
                    break;
                case "notification":
                    handleNotification(message);
                    break;
                case "session_keepalive":
                    break;
                case "session_reconnect":
                    log.warn("🔄 {} RECONNECT REQUEST - Twitch requesting reconnection [ID: {}]", clientType, messageId);
                    handleReconnect(message);
                    break;
                case "revocation":
                    log.warn("{} Twitch EventSub subscription revoked [{}]", clientType, messageId);
                    break;
                default:
                    log.warn("{} received unknown Twitch EventSub message type: {} [{}]",
                            clientType, messageType, messageId);
            }
        } catch (Exception e) {
            log.error("❌ {} ERROR processing Twitch message: {}", clientType, e.getMessage(), e);
        }
    }

    /**
     * Handle session welcome message with detailed logging
     */
    private void handleSessionWelcome(JsonNode message) {
        try {
            JsonNode payload = message.get("payload");
            JsonNode sessionNode = payload.get("session");
            this.sessionId = sessionNode.get("id").asText();

            long connectionDuration = System.currentTimeMillis() - connectionStartTime;
            log.info("🎯 {} Twitch session welcome received - Session ID: {} (connected in {} ms)",
                    clientType, sessionId, connectionDuration);

            if (eventBroadcaster != null) {
                eventBroadcaster.broadcastSessionWelcome(clientType + "_" + sessionId);
            }

            // Subscribe to events after session is established
            subscribeToEvents();

        } catch (Exception e) {
            log.error("❌ {} error handling session welcome: {}", clientType, e.getMessage(), e);
        }
    }

    /**
     * Handle notification from Twitch with detailed logging
     */
    private void handleNotification(JsonNode message) {
        try {
            JsonNode metadata = message.get("metadata");
            String subscriptionType = metadata.get("subscription_type").asText();
            JsonNode payload = message.get("payload");
            JsonNode event = payload.get("event");
            if (event == null || event.isNull()) {
                log.warn("{} Twitch EventSub notification {} has no event payload", clientType, subscriptionType);
                return;
            }

            // Route chat messages through the dedicated handler
            if ("channel.chat.message".equals(subscriptionType)) {
                if (chatMessageHandler != null) {
                    chatMessageHandler.processChatMessage(event);
                } else {
                    log.warn("{} chat message handler not available", clientType);
                    if (eventBroadcaster != null) {
                        eventBroadcaster.broadcastTwitchEvent(subscriptionType, event);
                    }
                }
            } else {
                // Broadcast other event types normally
                if (eventBroadcaster != null) {
                    eventBroadcaster.broadcastTwitchEvent(subscriptionType, event);
                }
            }

        } catch (Exception e) {
            log.error("❌ {} ERROR handling notification: {}", clientType, e.getMessage(), e);
        }
    }

    /**
     * Handle reconnect message from Twitch
     */
    private void handleReconnect(JsonNode message) {
        log.warn("{} Twitch requested reconnection", clientType);
        disconnect();
        scheduleReconnect();
    }

    /**
     * Schedule a reconnection attempt with exponential backoff and detailed logging
     */
    private void scheduleReconnect() {
        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            log.error("❌ {} max reconnection attempts ({}) reached - giving up", clientType, MAX_RECONNECT_ATTEMPTS);
            if (eventBroadcaster != null) {
                eventBroadcaster.broadcastError(clientType + " failed to reconnect after " + MAX_RECONNECT_ATTEMPTS + " attempts");
            }
            return;
        }

        long delayMs = RECONNECT_DELAY_MS * (long) Math.pow(2, reconnectAttempts);
        reconnectAttempts++;

        log.warn("🔄 {} RECONNECT SCHEDULED - Attempt: {}/{}, Delay: {} ms ({} seconds)",
                clientType, reconnectAttempts, MAX_RECONNECT_ATTEMPTS, delayMs, delayMs / 1000);

        new Thread(() -> {
            try {
                log.debug("   └─ {} waiting {} ms before reconnection attempt {}...", clientType, delayMs, reconnectAttempts);
                Thread.sleep(delayMs);
                connect();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("{} reconnect thread interrupted: {}", clientType, e.getMessage());
            }
        }, "TwitchWebSocketReconnect-" + clientType + "-" + reconnectAttempts).start();
    }

    /**
     * Get current session ID
     */
    public String getSessionId() {
        log.debug("{} session ID requested - Current: {}", clientType, sessionId != null ? sessionId : "null");
        return sessionId;
    }

    /**
     * Check if connected
     */
    public boolean isConnected() {
        boolean connected = twitchWebSocket != null && twitchWebSocket.isOpen();
        log.debug("{} connection status requested - Connected: {}", clientType, connected);
        return connected;
    }

    /**
     * Schedule a timeout check for session welcome with detailed logging
     */
    private void scheduleSessionWelcomeTimeout() {
        log.debug("📅 {} scheduling session welcome timeout check - Timeout: {} ms", clientType, SESSION_WELCOME_TIMEOUT_MS);

        new Thread(() -> {
            try {
                Thread.sleep(SESSION_WELCOME_TIMEOUT_MS);
                if (twitchWebSocket != null && !twitchWebSocket.isOpen()) {
                    log.error("❌ {} WebSocket is not open after timeout", clientType);
                    scheduleReconnect();
                } else if (twitchWebSocket != null && sessionId == null) {
                    log.error("❌ {} session welcome not received within {} ms - reconnecting...", clientType, SESSION_WELCOME_TIMEOUT_MS);
                    disconnect();
                    scheduleReconnect();
                } else if (sessionId != null) {
                    log.debug("✅ {} session welcome received in time - Session ID: {}", clientType, sessionId);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("{} session welcome timeout thread interrupted: {}", clientType, e.getMessage());
            }
        }, "TwitchSessionWelcomeTimeout-" + clientType).start();
    }
}
