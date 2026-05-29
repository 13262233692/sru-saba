package com.sru.saba.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SimulationControl {
    private boolean running;
    private double speedMultiplier;
    private double inletCO2;
    private double inletH2;
    private double temperature;
    private double pressure;
}
