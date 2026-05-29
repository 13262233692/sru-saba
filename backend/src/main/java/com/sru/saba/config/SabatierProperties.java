package com.sru.saba.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "sabatier")
public class SabatierProperties {

    private Simulation simulation = new Simulation();
    private Kinetics kinetics = new Kinetics();
    private Deactivation deactivation = new Deactivation();

    @Data
    public static class Simulation {
        private int gridSizeX = 20;
        private int gridSizeY = 20;
        private int gridSizeZ = 20;
        private double timeStep = 0.001;
        private int pushIntervalMs = 50;
        private double reactorLength = 0.5;
        private double reactorRadius = 0.1;
    }

    @Data
    public static class Kinetics {
        private double activationEnergy = 80000.0;
        private double preExponentialFactor = 1.0e6;
        private double reactionEnthalpy = -165000.0;
        private double diffusionCoefficient = 1.0e-5;
        private double flowVelocity = 0.5;
    }

    @Data
    public static class Deactivation {
        private boolean enabled = true;
        private double deactivationEnergy = 50000.0;
        private double deactivationPreExponential = 0.01;
        private int yieldHistoryMaxPoints = 200;
    }
}
