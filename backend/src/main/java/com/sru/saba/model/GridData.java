package com.sru.saba.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GridData {
    private String species;
    private int dimX;
    private int dimY;
    private int dimZ;
    private double[][][] data;
    private double minValue;
    private double maxValue;
    private double avgValue;
}
