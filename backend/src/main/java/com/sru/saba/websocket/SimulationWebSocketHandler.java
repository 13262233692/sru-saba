package com.sru.saba.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sru.saba.model.SimulationFrame;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Component
public class SimulationWebSocketHandler extends TextWebSocketHandler {

    private final ObjectMapper objectMapper;
    private final Set<WebSocketSession> activeSessions = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final AtomicInteger connectionCount = new AtomicInteger(0);

    public SimulationWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        activeSessions.add(session);
        int count = connectionCount.incrementAndGet();
        log.info("WebSocket connection established: {}, total connections: {}", session.getId(), count);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        log.debug("Received message from {}: {}", session.getId(), message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        activeSessions.remove(session);
        int count = connectionCount.decrementAndGet();
        log.info("WebSocket connection closed: {}, status: {}, total connections: {}",
                session.getId(), status, count);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.error("WebSocket transport error for session {}: {}", session.getId(), exception.getMessage());
        activeSessions.remove(session);
        connectionCount.decrementAndGet();
    }

    public void broadcastFrame(SimulationFrame frame) {
        if (activeSessions.isEmpty()) {
            return;
        }

        String json;
        try {
            json = objectMapper.writeValueAsString(frame);
        } catch (Exception e) {
            log.error("Failed to serialize simulation frame (frameId={}): {}", 
                    frame != null ? frame.getFrameId() : "null", e.getMessage());
            return;
        }

        if (json == null || json.isEmpty()) {
            log.warn("Serialized frame is empty, skipping broadcast");
            return;
        }

        TextMessage message = new TextMessage(json);
        java.util.List<WebSocketSession> staleSessions = new java.util.ArrayList<>();

        for (WebSocketSession session : activeSessions) {
            if (!session.isOpen()) {
                staleSessions.add(session);
                continue;
            }
            try {
                session.sendMessage(message);
            } catch (IOException e) {
                log.warn("Failed to send message to session {}: {}", session.getId(), e.getMessage());
                staleSessions.add(session);
            } catch (Exception e) {
                log.error("Unexpected error sending to session {}: {}", session.getId(), e.getMessage());
                staleSessions.add(session);
            }
        }

        if (!staleSessions.isEmpty()) {
            staleSessions.forEach(session -> {
                activeSessions.remove(session);
                connectionCount.decrementAndGet();
            });
        }
    }

    public int getActiveConnectionCount() {
        return activeSessions.size();
    }

    public boolean hasActiveConnections() {
        return !activeSessions.isEmpty();
    }
}
