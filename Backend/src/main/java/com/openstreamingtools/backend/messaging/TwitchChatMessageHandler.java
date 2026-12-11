package com.openstreamingtools.backend.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.openstreamingtools.backend.twitch.TwitchUtils;
import com.openstreamingtools.backend.twitch.UserType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Handles processing of Twitch chat messages and commands
 * Processes commands on the backend and propagates raw messages to frontend
 */
@Service
@Slf4j
public class TwitchChatMessageHandler {


    private final TwitchEventBroadcaster eventBroadcaster;

    @Autowired
    public TwitchChatMessageHandler(TwitchEventBroadcaster eventBroadcaster) {
        this.eventBroadcaster = eventBroadcaster;
    }

    /**
     * Process incoming chat message from Twitch
     * Handles commands and propagates raw message to frontend
     *
     * @param eventPayload The chat message event from Twitch
     */
    public void processChatMessage(JsonNode eventPayload) {
        try {
            String messageText = eventPayload.get("message") != null ?
                eventPayload.get("message").get("text").asText() : "";

            String chatterLogin = eventPayload.get("chatter_user_login") != null ?
                eventPayload.get("chatter_user_login").asText() : "unknown";

            log.trace("Processing Twitch chat message from {}: '{}'",
                chatterLogin, messageText);

            // Process chat commands
            processChatCommands(messageText, eventPayload);

            // Broadcast raw message to frontend
            eventBroadcaster.broadcastChatMessage(eventPayload);

        } catch (Exception e) {
            log.error("❌ ERROR processing chat message: {}", e.getMessage(), e);
            eventBroadcaster.broadcastError("Failed to process chat message: " + e.getMessage());
        }
    }

    /**
     * Process chat commands (e.g., !recommend, !shoutout, etc.)
     *
     * @param messageText The full message text
     * @param eventPayload The full event payload
     */
    private void processChatCommands(String messageText, JsonNode eventPayload) {
        try {
            log.trace("Checking chat message for commands");

            // Handle !recommend command
            if (messageText.trim().equalsIgnoreCase("!recommend")) {
                log.debug("Processing !recommend command");
                handleRecommendCommand(eventPayload);
            }
            // Handle !shoutout command
            else if (messageText.trim().startsWith("!shoutout ") || messageText.trim().startsWith("!so ")) {
                log.debug("Processing shoutout command");
                handleShoutoutCommand(messageText);
            }
            // Add more commands here as needed
            else {
                log.trace("Regular chat message; no command detected");
            }

        } catch (Exception e) {
            log.error("❌ ERROR processing chat commands: {}", e.getMessage(), e);
        }
    }

    /**
     * Handle !recommend command
     * Gets a song recommendation in the current key
     */
    private void handleRecommendCommand(JsonNode eventPayload) {
        try {
            log.debug("Broadcasting recommend command to frontend");
            // This will be handled by frontend listening to a dedicated topic
            // Backend just broadcasts the command request
            eventBroadcaster.broadcastChatCommand("recommend", eventPayload);
            log.debug("Recommend command broadcasted");
        } catch (Exception e) {
            log.error("❌ ERROR handling recommend command: {}", e.getMessage(), e);
        }
    }

    /**
     * Handle !shoutout or !so command
     * Sends a shoutout message to Twitch chat
     */
    private void handleShoutoutCommand(String messageText) {
        try {
            String targetUser = messageText.replaceAll("^!(?:shoutout|so)\\s+", "").trim();
            if (targetUser.isEmpty()) {
                log.warn("⚠️ SHOUTOUT COMMAND INVALID - No target user specified");
                return;
            }

            // Remove @ prefix if present
            if (targetUser.startsWith("@")) {
                targetUser = targetUser.substring(1);
            }

            log.debug("Sending shoutout command for {}", targetUser);
            TwitchUtils.sendToChat("/shoutout " + targetUser, UserType.BROADCASTER);
            log.debug("Shoutout command sent for {}", targetUser);

        } catch (Exception e) {
            log.error("❌ ERROR handling shoutout command: {}", e.getMessage(), e);
        }
    }
}
