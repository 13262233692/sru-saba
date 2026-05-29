package com.sru.saba.service;

import com.sru.saba.config.SabatierProperties;
import com.sru.saba.model.SimulationControl;
import com.sru.saba.model.SimulationFrame;
import com.sru.saba.solver.SabatierPdeSolver;
import com.sru.saba.websocket.SimulationWebSocketHandler;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Service
public class SimulationService {

    private final SabatierPdeSolver solver;
    private final SimulationWebSocketHandler webSocketHandler;
    private final SabatierProperties properties;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean running = new AtomicBoolean(true);

    @Getter
    private volatile SimulationFrame lastFrame;

    private long lastPushTime = 0;

    public SimulationService(SabatierPdeSolver solver,
                             SimulationWebSocketHandler webSocketHandler,
                             SabatierProperties properties) {
        this.solver = solver;
        this.webSocketHandler = webSocketHandler;
        this.properties = properties;
    }

    @PostConstruct
    public void start() {
        log.info("Starting Sabatier simulation service...");
        executor.submit(this::simulationLoop);
    }

    @PreDestroy
    public void stop() {
        log.info("Stopping Sabatier simulation service...");
        running.set(false);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Async
    private void simulationLoop() {
        log.info("Simulation loop started");
        int stepsPerFrame = 10;
        int consecutiveErrors = 0;
        final int maxConsecutiveErrors = 5;

        while (running.get()) {
            try {
                for (int i = 0; i < stepsPerFrame; i++) {
                    solver.step();
                }

                consecutiveErrors = 0;

                long currentTime = System.currentTimeMillis();
                int pushInterval = properties.getSimulation().getPushIntervalMs();

                if (currentTime - lastPushTime >= pushInterval) {
                    lastFrame = solver.getCurrentFrame();
                    if (webSocketHandler.hasActiveConnections()) {
                        webSocketHandler.broadcastFrame(lastFrame);
                    }
                    lastPushTime = currentTime;
                }

                long sleepTime = Math.max(0, pushInterval / stepsPerFrame);
                Thread.sleep(sleepTime);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                consecutiveErrors++;
                log.error("Error in simulation loop ({}/{}): {}", 
                        consecutiveErrors, maxConsecutiveErrors, e.getMessage(), e);
                
                if (consecutiveErrors >= maxConsecutiveErrors) {
                    log.warn("Too many consecutive errors, resetting simulation...");
                    try {
                        solver.reset();
                        consecutiveErrors = 0;
                    } catch (Exception resetEx) {
                        log.error("Failed to reset solver: {}", resetEx.getMessage());
                    }
                }
                
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        log.info("Simulation loop stopped");
    }

    public SimulationControl getControl() {
        return solver.getControl();
    }

    public void updateControl(SimulationControl control) {
        solver.updateControl(control);
        log.info("Updated simulation control: {}", control);
    }

    public void resetSimulation() {
        solver.reset();
        log.info("Simulation reset");
    }

    public double getCurrentTime() {
        return solver.getCurrentTime();
    }

    public int getConnectionCount() {
        return webSocketHandler.getActiveConnectionCount();
    }
}
