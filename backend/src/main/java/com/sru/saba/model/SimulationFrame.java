package com.sru.saba.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SimulationFrame {
    private long frameId;
    private double time;
    private Instant timestamp;
    private GridData co2;
    private GridData h2;
    private GridData ch4;
    private GridData h2o;
    private double avgFlowVelocity;
    private double maxConcentration;
    private double reactionProgress;
    private List<Double> flowProfile;
    private double catalystActivity;
    private double ch4YieldRate;
    private List<Double> yieldHistoryTimes;
    private List<Double> yieldHistoryValues;
}
