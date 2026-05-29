package com.sru.saba.controller;

import com.sru.saba.model.SimulationControl;
import com.sru.saba.model.SimulationFrame;
import com.sru.saba.service.SimulationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/simulation")
public class SimulationController {

    private final SimulationService simulationService;

    public SimulationController(SimulationService simulationService) {
        this.simulationService = simulationService;
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getStatus() {
        Map<String, Object> status = new HashMap<>();
        status.put("currentTime", simulationService.getCurrentTime());
        status.put("connections", simulationService.getConnectionCount());
        status.put("control", simulationService.getControl());
        status.put("hasData", simulationService.getLastFrame() != null);
        return ResponseEntity.ok(status);
    }

    @GetMapping("/frame")
    public ResponseEntity<SimulationFrame> getCurrentFrame() {
        SimulationFrame frame = simulationService.getLastFrame();
        if (frame == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(frame);
    }

    @GetMapping("/control")
    public ResponseEntity<SimulationControl> getControl() {
        return ResponseEntity.ok(simulationService.getControl());
    }

    @PutMapping("/control")
    public ResponseEntity<SimulationControl> updateControl(@RequestBody SimulationControl control) {
        log.info("Received control update: {}", control);
        simulationService.updateControl(control);
        return ResponseEntity.ok(simulationService.getControl());
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, String>> resetSimulation() {
        simulationService.resetSimulation();
        Map<String, String> response = new HashMap<>();
        response.put("message", "Simulation reset successfully");
        return ResponseEntity.ok(response);
    }

    @GetMapping("/info")
    public ResponseEntity<Map<String, Object>> getInfo() {
        Map<String, Object> info = new HashMap<>();
        info.put("name", "Sabatier Reaction PDE Simulator");
        info.put("version", "1.0.0");
        info.put("reaction", "CO2 + 4H2 → CH4 + 2H2O");
        info.put("description", "3D Convection-Diffusion-Reaction PDE solver with real-time WebSocket streaming");
        info.put("websocketEndpoint", "/api/ws/simulation");
        return ResponseEntity.ok(info);
    }
}
