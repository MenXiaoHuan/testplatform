package com.example.platform.evaluation.abtest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** AbStatistics 单测 —— 配对 t 检验的统计量、p 值与边界情况。 */
class AbStatisticsTest {

    @Test
    void shouldDetectSignificantImprovement() {
        // 实验组每条都稳定高于对照组（差值在 7~13 之间波动），差异显著
        double[] control = {60, 62, 58, 61, 59, 63, 57, 60, 62, 58};
        double[] treatment = {72, 70, 69, 70, 72, 70, 67, 72, 70, 68};

        AbStatistics.PairedTTestResult result = AbStatistics.pairedTTest(treatment, control, 0.05);

        assertThat(result.pairedCount()).isEqualTo(10);
        assertThat(result.degreesOfFreedom()).isEqualTo(9);
        assertThat(result.meanDifference()).isCloseTo(10.0, within(1e-6));
        assertThat(result.stdDevDifference()).isGreaterThan(0);
        assertThat(result.tStatistic()).isGreaterThan(0);
        assertThat(result.pValue()).isLessThan(0.05);
        assertThat(result.significant(0.05)).isTrue();
        assertThat(result.ciLower()).isGreaterThan(0);
        assertThat(result.cohenDz()).isGreaterThan(0);
    }

    @Test
    void shouldNotRejectWhenDifferenceIsNoise() {
        double[] control = {70, 65, 80, 72, 68, 75, 60, 78, 66, 71};
        double[] treatment = {71, 64, 79, 74, 67, 76, 61, 77, 65, 72};

        AbStatistics.PairedTTestResult result = AbStatistics.pairedTTest(treatment, control, 0.05);

        assertThat(result.meanDifference()).isCloseTo(0.0, within(1.0));
        assertThat(result.pValue()).isGreaterThan(0.05);
        assertThat(result.significant(0.05)).isFalse();
    }

    @Test
    void shouldReturnNoConclusionWhenSamplesAreInsufficient() {
        AbStatistics.PairedTTestResult result =
                AbStatistics.pairedTTest(new double[]{80}, new double[]{70}, 0.05);

        assertThat(result.pairedCount()).isEqualTo(1);
        assertThat(result.pValue()).isEqualTo(1.0);
        assertThat(result.significant(0.05)).isFalse();
    }

    @Test
    void shouldHandleZeroVarianceWithoutInfinity() {
        double[] control = {50, 50, 50, 50};
        double[] treatment = {60, 60, 60, 60};

        AbStatistics.PairedTTestResult result = AbStatistics.pairedTTest(treatment, control, 0.05);

        assertThat(Double.isFinite(result.tStatistic())).isTrue();
        assertThat(Double.isFinite(result.cohenDz())).isTrue();
        assertThat(result.pValue()).isLessThan(0.05);
        assertThat(result.significant(0.05)).isTrue();
    }

    @Test
    void shouldTreatIdenticalScoresAsNoDifference() {
        double[] control = {70, 70, 70};
        double[] treatment = {70, 70, 70};

        AbStatistics.PairedTTestResult result = AbStatistics.pairedTTest(treatment, control, 0.05);

        assertThat(result.meanDifference()).isEqualTo(0.0);
        assertThat(result.tStatistic()).isEqualTo(0.0);
        assertThat(result.pValue()).isEqualTo(1.0);
        assertThat(result.significant(0.05)).isFalse();
    }

    @Test
    void shouldComputeMeanAndStdDev() {
        double[] values = {60, 70, 80};

        assertThat(AbStatistics.mean(values)).isCloseTo(70.0, within(1e-9));
        assertThat(AbStatistics.stdDev(values)).isCloseTo(10.0, within(1e-9));
        assertThat(AbStatistics.mean(new double[0])).isEqualTo(0.0);
        assertThat(AbStatistics.stdDev(new double[]{1})).isEqualTo(0.0);
    }
}
