package com.example.platform.evaluation.common;

/** A/B 实验状态枚举。 */
public enum ABExperimentStatus {
    DRAFT,
    RUNNING,
    PAUSED,
    COMPLETED,
    /** 执行期出现不可恢复错误（目标不可用 / 评测集为空等）。 */
    FAILED
}
