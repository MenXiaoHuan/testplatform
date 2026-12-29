package com.example.platform.evaluation.abtest;

import org.apache.commons.math3.distribution.TDistribution;
import org.apache.commons.math3.stat.inference.TTest;

/**
 * A/B 显著性检验 —— 配对样本 t 检验。
 *
 * <p>A/B 实验对同一条评测集用例同时跑对照组与实验组，属于配对设计：
 * 差值 d_i = 实验组得分 − 对照组得分，检验 H0：E[d] = 0。
 * 自由度 df = n − 1，双侧 p 值由 t 分布给出。
 */
public final class AbStatistics {

    /** 标准差下限：避免方差为 0 时 t 统计量出现 Infinity（JSON 无法序列化）。 */
    private static final double MIN_STD_DEV = 1e-12;

    private AbStatistics() {}

    /**
     * 配对 t 检验结果。
     *
     * @param pairedCount        参与检验的配对样本数
     * @param meanDifference     平均差值（实验组 − 对照组）
     * @param stdDevDifference   差值标准差
     * @param tStatistic         t 统计量
     * @param degreesOfFreedom   自由度
     * @param pValue             双侧 p 值
     * @param ciLower            平均差值的置信区间下界
     * @param ciUpper            平均差值的置信区间上界
     * @param cohenDz            效应量（配对设计下的 Cohen's dz）
     */
    public record PairedTTestResult(
            int pairedCount,
            double meanDifference,
            double stdDevDifference,
            double tStatistic,
            int degreesOfFreedom,
            double pValue,
            double ciLower,
            double ciUpper,
            double cohenDz) {

        /** 样本量不足（< 2）时无法做检验，任何显著性判断都应为 false。 */
        public boolean significant(double alpha) {
            return pairedCount >= 2 && pValue < alpha;
        }
    }

    /** 均值；空数组返回 0。 */
    public static double mean(double[] values) {
        if (values == null || values.length == 0) return 0;
        double sum = 0;
        for (double value : values) sum += value;
        return sum / values.length;
    }

    /** 样本标准差（无偏估计，n−1）；样本量不足返回 0。 */
    public static double stdDev(double[] values) {
        if (values == null || values.length < 2) return 0;
        double mean = mean(values);
        double sumSquares = 0;
        for (double value : values) sumSquares += (value - mean) * (value - mean);
        return Math.sqrt(sumSquares / (values.length - 1));
    }

    /**
     * 对实验组与对照组得分做配对 t 检验。
     *
     * @param treatment 实验组逐样本得分
     * @param control   对照组逐样本得分（与 treatment 按下标一一配对）
     * @param alpha     显著性水平（常用 0.05）
     */
    public static PairedTTestResult pairedTTest(double[] treatment, double[] control, double alpha) {
        int n = Math.min(treatment == null ? 0 : treatment.length, control == null ? 0 : control.length);
        if (n < 2) {
            return new PairedTTestResult(n, 0, 0, 0, Math.max(n - 1, 0), 1.0, 0, 0, 0);
        }

        double[] pairedTreatment = java.util.Arrays.copyOf(treatment, n);
        double[] pairedControl = java.util.Arrays.copyOf(control, n);
        double[] diff = new double[n];
        for (int i = 0; i < n; i++) {
            diff[i] = pairedTreatment[i] - pairedControl[i];
        }
        double mean = mean(diff);
        double stdDev = stdDev(diff);
        double safeStdDev = Math.max(stdDev, MIN_STD_DEV);
        int df = n - 1;

        TDistribution distribution = new TDistribution(df);
        double tStatistic;
        if (stdDev < MIN_STD_DEV) {
            // 所有差值完全相同：直接按 0 差值 / 非零差值给结论，避免除零
            tStatistic = mean == 0 ? 0 : Math.signum(mean) * Math.sqrt(n) * mean / safeStdDev;
        } else {
            tStatistic = new TTest().pairedT(pairedTreatment, pairedControl);
        }
        double pValue = 2 * (1 - distribution.cumulativeProbability(Math.abs(tStatistic)));
        double tCritical = distribution.inverseCumulativeProbability(1 - alpha / 2);
        double margin = tCritical * safeStdDev / Math.sqrt(n);

        return new PairedTTestResult(
                n,
                mean,
                stdDev,
                tStatistic,
                df,
                clampProbability(pValue),
                mean - margin,
                mean + margin,
                mean / safeStdDev);
    }

    private static double clampProbability(double value) {
        if (Double.isNaN(value)) return 1.0;
        return Math.max(0.0, Math.min(1.0, value));
    }
}
