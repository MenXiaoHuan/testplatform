package com.example.platform.evaluation.target;

/** 健康检查结果。 */
public record HealthCheckResult(Status status, String message, Long latencyMs) {
    public enum Status { REACHABLE, UNREACHABLE, AUTH_FAILED, UNAVAILABLE }

    public static HealthCheckResult reachable(long latency) {
        return new HealthCheckResult(Status.REACHABLE, "OK", latency);
    }
    public static HealthCheckResult unreachable(String message) {
        return new HealthCheckResult(Status.UNREACHABLE, message, null);
    }
    public static HealthCheckResult authFailed(String message) {
        return new HealthCheckResult(Status.AUTH_FAILED, message, null);
    }
    public static HealthCheckResult unavailable(String message) {
        return new HealthCheckResult(Status.UNAVAILABLE, message, null);
    }
}
