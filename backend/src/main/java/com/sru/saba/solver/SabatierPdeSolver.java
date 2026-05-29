package com.sru.saba.solver;

import com.sru.saba.config.SabatierProperties;
import com.sru.saba.model.GridData;
import com.sru.saba.model.SimulationControl;
import com.sru.saba.model.SimulationFrame;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.math3.util.FastMath;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
@Component
public class SabatierPdeSolver {

    private static final double R_GAS = 8.314;
    private static final double STOICHIOMETRIC_H2 = 4.0;
    private static final double STOICHIOMETRIC_CH4 = 1.0;
    private static final double STOICHIOMETRIC_H2O = 2.0;

    private final SabatierProperties properties;

    @Getter
    private double[][][] co2;
    @Getter
    private double[][][] h2;
    @Getter
    private double[][][] ch4;
    @Getter
    private double[][][] h2o;
    @Getter
    private double[][][] velocityX;
    @Getter
    private double[][][] velocityY;
    @Getter
    private double[][][] velocityZ;

    private double[][][] co2Next;
    private double[][][] h2Next;
    private double[][][] ch4Next;
    private double[][][] h2oNext;

    private int nx, ny, nz;
    private double dx, dy, dz;
    private double dt;

    @Getter
    private double currentTime = 0.0;
    private final AtomicLong frameId = new AtomicLong(0);

    @Getter
    private double catalystActivity = 1.0;

    private final LinkedList<Double> yieldHistoryTimes = new LinkedList<>();
    private final LinkedList<Double> yieldHistoryValues = new LinkedList<>();
    private double lastYieldRecordTime = -1.0;

    @Getter
    private SimulationControl control;

    public SabatierPdeSolver(SabatierProperties properties) {
        this.properties = properties;
        this.control = SimulationControl.builder()
                .running(true)
                .speedMultiplier(1.0)
                .inletCO2(1.0)
                .inletH2(4.0)
                .temperature(573.15)
                .pressure(101325.0)
                .build();
        initializeGrid();
        initializeVelocityField();
        log.info("Sabatier PDE Solver initialized with grid: {}x{}x{}", nx, ny, nz);
    }

    private void initializeGrid() {
        var sim = properties.getSimulation();
        nx = sim.getGridSizeX();
        ny = sim.getGridSizeY();
        nz = sim.getGridSizeZ();

        double length = sim.getReactorLength();
        double radius = sim.getReactorRadius();

        dx = length / nx;
        dy = 2.0 * radius / ny;
        dz = 2.0 * radius / nz;
        dt = sim.getTimeStep();

        co2 = new double[nx][ny][nz];
        h2 = new double[nx][ny][nz];
        ch4 = new double[nx][ny][nz];
        h2o = new double[nx][ny][nz];

        co2Next = new double[nx][ny][nz];
        h2Next = new double[nx][ny][nz];
        ch4Next = new double[nx][ny][nz];
        h2oNext = new double[nx][ny][nz];

        velocityX = new double[nx][ny][nz];
        velocityY = new double[nx][ny][nz];
        velocityZ = new double[nx][ny][nz];

        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    double r = Math.sqrt(
                            Math.pow((j - ny / 2.0) * dy, 2) +
                            Math.pow((k - nz / 2.0) * dz, 2)
                    );
                    if (r <= properties.getSimulation().getReactorRadius()) {
                        co2[i][j][k] = 0.0;
                        h2[i][j][k] = 0.0;
                        ch4[i][j][k] = 0.0;
                        h2o[i][j][k] = 0.0;
                    } else {
                        co2[i][j][k] = -1.0;
                        h2[i][j][k] = -1.0;
                        ch4[i][j][k] = -1.0;
                        h2o[i][j][k] = -1.0;
                    }
                }
            }
        }
    }

    private void initializeVelocityField() {
        double baseVelocity = properties.getKinetics().getFlowVelocity();
        double radius = properties.getSimulation().getReactorRadius();

        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    double r = Math.sqrt(
                            Math.pow((j - ny / 2.0) * dy, 2) +
                            Math.pow((k - nz / 2.0) * dz, 2)
                    );
                    if (r <= radius) {
                        double rNorm = r / radius;
                        velocityX[i][j][k] = 2.0 * baseVelocity * (1.0 - rNorm * rNorm);
                        velocityY[i][j][k] = 0.01 * baseVelocity * FastMath.sin(i * 0.5) * (j - ny / 2.0) / ny;
                        velocityZ[i][j][k] = 0.01 * baseVelocity * FastMath.cos(i * 0.5) * (k - nz / 2.0) / nz;
                    } else {
                        velocityX[i][j][k] = 0.0;
                        velocityY[i][j][k] = 0.0;
                        velocityZ[i][j][k] = 0.0;
                    }
                }
            }
        }
    }

    private static final double MAX_SUB_STEPS = 64;
    private static final double STABILITY_SAFETY_FACTOR = 0.4;
    private static final double MAX_CONCENTRATION_CAP = 100.0;

    public void step() {
        if (!control.isRunning()) {
            return;
        }

        double effectiveDt = dt * control.getSpeedMultiplier();

        double D = properties.getKinetics().getDiffusionCoefficient();
        double A = properties.getKinetics().getPreExponentialFactor();
        double Ea = properties.getKinetics().getActivationEnergy();
        double T = control.getTemperature();

        double reactionRateConstant = A * FastMath.exp(-Ea / (R_GAS * T));

        updateCatalystActivity();
        double effectiveRateConstant = reactionRateConstant * catalystActivity;

        double dtDiffusion = computeDiffusionStabilityLimit(D);
        double dtAdvection = computeAdvectionStabilityLimit();
        double dtReaction = computeReactionStabilityLimit(effectiveRateConstant);
        double dtStable = STABILITY_SAFETY_FACTOR * Math.min(Math.min(dtDiffusion, dtAdvection), dtReaction);

        int subSteps = Math.max(1, (int) Math.ceil(effectiveDt / dtStable));
        subSteps = Math.min(subSteps, (int) MAX_SUB_STEPS);
        double subDt = effectiveDt / subSteps;

        if (subSteps > 1) {
            log.debug("Adaptive sub-stepping: {} sub-steps, subDt={}, effectiveRateConstant={}, catalystActivity={}", 
                    subSteps, subDt, effectiveRateConstant, catalystActivity);
        }

        for (int s = 0; s < subSteps; s++) {
            applyBoundaryConditions();
            advanceSubStep(subDt, D, effectiveRateConstant);
        }

        sanitizeGrid();
        currentTime += effectiveDt;
        recordYieldHistory();
    }

    private double computeDiffusionStabilityLimit(double D) {
        double minDx2 = Math.min(Math.min(dx * dx, dy * dy), dz * dz);
        return minDx2 / (6.0 * D);
    }

    private double computeAdvectionStabilityLimit() {
        double maxV = 0.0;
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    if (co2[i][j][k] >= 0) {
                        maxV = Math.max(maxV, Math.abs(velocityX[i][j][k]));
                        maxV = Math.max(maxV, Math.abs(velocityY[i][j][k]));
                        maxV = Math.max(maxV, Math.abs(velocityZ[i][j][k]));
                    }
                }
            }
        }
        if (maxV < 1e-12) return Double.MAX_VALUE;
        return Math.min(Math.min(dx, dy), dz) / maxV;
    }

    private double computeReactionStabilityLimit(double reactionRateConstant) {
        double maxCco2 = 0.0;
        double maxCh2 = 0.0;
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    if (co2[i][j][k] > 0) {
                        maxCco2 = Math.max(maxCco2, co2[i][j][k]);
                        maxCh2 = Math.max(maxCh2, h2[i][j][k]);
                    }
                }
            }
        }
        double maxStoich = Math.max(STOICHIOMETRIC_H2, 
                            Math.max(STOICHIOMETRIC_CH4, STOICHIOMETRIC_H2O));
        double maxRate = reactionRateConstant * maxCco2 * Math.pow(Math.max(maxCh2, 1e-12), 0.5);
        if (maxRate < 1e-12) return Double.MAX_VALUE;
        return 1.0 / (maxStoich * maxRate);
    }

    private void advanceSubStep(double subDt, double D, double reactionRateConstant) {
        for (int i = 1; i < nx - 1; i++) {
            for (int j = 1; j < ny - 1; j++) {
                for (int k = 1; k < nz - 1; k++) {
                    if (co2[i][j][k] < 0) continue;

                    double cCO2 = Math.max(0, co2[i][j][k]);
                    double cH2 = Math.max(0, h2[i][j][k]);

                    double rawRate = reactionRateConstant * cCO2 * Math.pow(cH2, 0.5);

                    double maxConsumableCO2 = cCO2 / subDt;
                    double maxConsumableH2 = cH2 / (STOICHIOMETRIC_H2 * subDt);
                    double rateLimit = Math.min(Math.min(maxConsumableCO2, maxConsumableH2), 
                                            rawRate * STABILITY_SAFETY_FACTOR * 2.0);
                    double rate = Math.min(rawRate, rateLimit);

                    double d2co2 = computeLaplacian(co2, i, j, k);
                    double d2h2 = computeLaplacian(h2, i, j, k);
                    double d2ch4 = computeLaplacian(ch4, i, j, k);
                    double d2h2o = computeLaplacian(h2o, i, j, k);

                    double gradCO2 = computeAdvection(co2, velocityX, velocityY, velocityZ, i, j, k);
                    double gradH2 = computeAdvection(h2, velocityX, velocityY, velocityZ, i, j, k);
                    double gradCH4 = computeAdvection(ch4, velocityX, velocityY, velocityZ, i, j, k);
                    double gradH2O = computeAdvection(h2o, velocityX, velocityY, velocityZ, i, j, k);

                    double rCO2 = -rate;
                    double rH2 = -STOICHIOMETRIC_H2 * rate;
                    double rCH4 = STOICHIOMETRIC_CH4 * rate;
                    double rH2O = STOICHIOMETRIC_H2O * rate;

                    co2Next[i][j][k] = safeClamp(co2[i][j][k] + subDt * (D * d2co2 - gradCO2 + rCO2));
                    h2Next[i][j][k] = safeClamp(h2[i][j][k] + subDt * (D * d2h2 - gradH2 + rH2));
                    ch4Next[i][j][k] = safeClamp(ch4[i][j][k] + subDt * (D * d2ch4 - gradCH4 + rCH4));
                    h2oNext[i][j][k] = safeClamp(h2o[i][j][k] + subDt * (D * d2h2o - gradH2O + rH2O));
                }
            }
        }

        swapBuffers();
    }

    private double safeClamp(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.min(Math.max(0.0, value), MAX_CONCENTRATION_CAP);
    }

    private void sanitizeGrid() {
        sanitizeField(co2);
        sanitizeField(h2);
        sanitizeField(ch4);
        sanitizeField(h2o);
    }

    private void sanitizeField(double[][][] field) {
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    if (!Double.isFinite(field[i][j][k])) {
                        field[i][j][k] = 0.0;
                    } else if (field[i][j][k] > MAX_CONCENTRATION_CAP) {
                        field[i][j][k] = MAX_CONCENTRATION_CAP;
                    }
                }
            }
        }
    }

    private double safeGridValue(double val) {
        if (!Double.isFinite(val) || val < 0) return 0.0;
        return val;
    }

    private double computeLaplacian(double[][][] f, int i, int j, int k) {
        double fc  = safeGridValue(f[i][j][k]);
        double fxp = safeGridValue(f[i + 1][j][k]);
        double fxm = safeGridValue(f[i - 1][j][k]);
        double fyp = safeGridValue(f[i][j + 1][k]);
        double fym = safeGridValue(f[i][j - 1][k]);
        double fzp = safeGridValue(f[i][j][k + 1]);
        double fzm = safeGridValue(f[i][j][k - 1]);

        double d2x = (fxp - 2 * fc + fxm) / (dx * dx);
        double d2y = (fyp - 2 * fc + fym) / (dy * dy);
        double d2z = (fzp - 2 * fc + fzm) / (dz * dz);
        return d2x + d2y + d2z;
    }

    private double computeAdvection(double[][][] f, double[][][] vx, double[][][] vy, double[][][] vz,
                                    int i, int j, int k) {
        double fc  = safeGridValue(f[i][j][k]);
        double dfx, dfy, dfz;

        if (vx[i][j][k] > 0) {
            dfx = vx[i][j][k] * (fc - safeGridValue(f[i - 1][j][k])) / dx;
        } else {
            dfx = vx[i][j][k] * (safeGridValue(f[i + 1][j][k]) - fc) / dx;
        }

        if (vy[i][j][k] > 0) {
            dfy = vy[i][j][k] * (fc - safeGridValue(f[i][j - 1][k])) / dy;
        } else {
            dfy = vy[i][j][k] * (safeGridValue(f[i][j + 1][k]) - fc) / dy;
        }

        if (vz[i][j][k] > 0) {
            dfz = vz[i][j][k] * (fc - safeGridValue(f[i][j][k - 1])) / dz;
        } else {
            dfz = vz[i][j][k] * (safeGridValue(f[i][j][k + 1]) - fc) / dz;
        }

        return dfx + dfy + dfz;
    }

    private void applyBoundaryConditions() {
        for (int j = 0; j < ny; j++) {
            for (int k = 0; k < nz; k++) {
                if (co2[0][j][k] >= 0) {
                    double r = Math.sqrt(
                            Math.pow((j - ny / 2.0) * dy, 2) +
                            Math.pow((k - nz / 2.0) * dz, 2)
                    );
                    double rNorm = r / properties.getSimulation().getReactorRadius();
                    double profile = Math.exp(-rNorm * rNorm * 2.0);

                    co2[0][j][k] = control.getInletCO2() * profile;
                    h2[0][j][k] = control.getInletH2() * profile;
                    ch4[0][j][k] = 0.0;
                    h2o[0][j][k] = 0.0;
                }
            }
        }

        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    double r = Math.sqrt(
                            Math.pow((j - ny / 2.0) * dy, 2) +
                            Math.pow((k - nz / 2.0) * dz, 2)
                    );
                    if (r > properties.getSimulation().getReactorRadius()) {
                        co2[i][j][k] = -1.0;
                        h2[i][j][k] = -1.0;
                        ch4[i][j][k] = -1.0;
                        h2o[i][j][k] = -1.0;
                    }
                }
            }
        }
    }

    private void swapBuffers() {
        double[][][] temp;

        temp = co2; co2 = co2Next; co2Next = temp;
        temp = h2; h2 = h2Next; h2Next = temp;
        temp = ch4; ch4 = ch4Next; ch4Next = temp;
        temp = h2o; h2o = h2oNext; h2oNext = temp;
    }

    public SimulationFrame getCurrentFrame() {
        return SimulationFrame.builder()
                .frameId(frameId.incrementAndGet())
                .time(currentTime)
                .timestamp(Instant.now())
                .co2(createGridData("CO2", co2))
                .h2(createGridData("H2", h2))
                .ch4(createGridData("CH4", ch4))
                .h2o(createGridData("H2O", h2o))
                .avgFlowVelocity(computeAvgVelocity())
                .maxConcentration(computeMaxConcentration())
                .reactionProgress(computeReactionProgress())
                .flowProfile(computeFlowProfile())
                .catalystActivity(catalystActivity)
                .ch4YieldRate(computeCh4YieldRate())
                .yieldHistoryTimes(getYieldHistoryTimes())
                .yieldHistoryValues(getYieldHistoryValues())
                .build();
    }

    private GridData createGridData(String species, double[][][] data) {
        double min = Double.MAX_VALUE;
        double max = Double.MIN_VALUE;
        double sum = 0.0;
        int count = 0;

        double[][][] sanitizedData = new double[nx][ny][nz];

        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    double val = data[i][j][k];
                    if (!Double.isFinite(val)) {
                        val = 0.0;
                    }
                    if (val < 0) {
                        sanitizedData[i][j][k] = -1.0;
                        continue;
                    }
                    sanitizedData[i][j][k] = val;
                    min = Math.min(min, val);
                    max = Math.max(max, val);
                    sum += val;
                    count++;
                }
            }
        }

        if (count == 0) {
            min = 0.0;
            max = 0.0;
        }

        return GridData.builder()
                .species(species)
                .dimX(nx)
                .dimY(ny)
                .dimZ(nz)
                .data(sanitizedData)
                .minValue(min)
                .maxValue(max)
                .avgValue(count > 0 ? sum / count : 0.0)
                .build();
    }

    private double computeAvgVelocity() {
        double sum = 0.0;
        int count = 0;
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    if (co2[i][j][k] >= 0) {
                        double v = Math.sqrt(
                                velocityX[i][j][k] * velocityX[i][j][k] +
                                velocityY[i][j][k] * velocityY[i][j][k] +
                                velocityZ[i][j][k] * velocityZ[i][j][k]
                        );
                        sum += v;
                        count++;
                    }
                }
            }
        }
        return count > 0 ? sum / count : 0.0;
    }

    private double computeMaxConcentration() {
        double max = 0.0;
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    double val = ch4[i][j][k];
                    if (Double.isFinite(val) && val > max) {
                        max = val;
                    }
                }
            }
        }
        return max;
    }

    private double computeReactionProgress() {
        double totalCO2In = 0.0;
        double totalCO2Out = 0.0;

        for (int j = 0; j < ny; j++) {
            for (int k = 0; k < nz; k++) {
                double inlet = co2[0][j][k];
                if (Double.isFinite(inlet) && inlet >= 0) {
                    totalCO2In += inlet;
                }
                double outlet = co2[nx - 1][j][k];
                if (Double.isFinite(outlet) && outlet >= 0) {
                    totalCO2Out += outlet;
                }
            }
        }

        double progress = totalCO2In > 0 ? (totalCO2In - totalCO2Out) / totalCO2In * 100.0 : 0.0;
        return Double.isFinite(progress) ? Math.max(0.0, Math.min(100.0, progress)) : 0.0;
    }

    private List<Double> computeFlowProfile() {
        List<Double> profile = new ArrayList<>();
        int centerJ = ny / 2;
        int centerK = nz / 2;

        for (int i = 0; i < nx; i++) {
            profile.add(velocityX[i][centerJ][centerK]);
        }
        return profile;
    }

    private void updateCatalystActivity() {
        var deact = properties.getDeactivation();
        if (!deact.isEnabled()) {
            catalystActivity = 1.0;
            return;
        }

        double Ed = deact.getDeactivationEnergy();
        double Ad = deact.getDeactivationPreExponential();
        double T = control.getTemperature();

        double kd = Ad * FastMath.exp(-Ed / (R_GAS * T));
        catalystActivity = FastMath.exp(-kd * currentTime);

        if (catalystActivity < 0.001) {
            catalystActivity = 0.001;
        }
    }

    private void recordYieldHistory() {
        double recordInterval = 0.5;
        if (currentTime - lastYieldRecordTime < recordInterval && lastYieldRecordTime >= 0) {
            return;
        }
        lastYieldRecordTime = currentTime;

        double ch4Yield = computeCh4YieldRate();
        int maxPoints = properties.getDeactivation().getYieldHistoryMaxPoints();

        yieldHistoryTimes.add(currentTime);
        yieldHistoryValues.add(ch4Yield);

        while (yieldHistoryTimes.size() > maxPoints) {
            yieldHistoryTimes.removeFirst();
            yieldHistoryValues.removeFirst();
        }
    }

    private double computeCh4YieldRate() {
        return computeReactionProgress();
    }

    public List<Double> getYieldHistoryTimes() {
        return new ArrayList<>(yieldHistoryTimes);
    }

    public List<Double> getYieldHistoryValues() {
        return new ArrayList<>(yieldHistoryValues);
    }

    public void updateControl(SimulationControl newControl) {
        this.control = newControl;
    }

    public void reset() {
        currentTime = 0.0;
        frameId.set(0);
        catalystActivity = 1.0;
        yieldHistoryTimes.clear();
        yieldHistoryValues.clear();
        lastYieldRecordTime = -1.0;
        initializeGrid();
        initializeVelocityField();
    }
}
