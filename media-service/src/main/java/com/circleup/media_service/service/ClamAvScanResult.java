package com.circleup.media_service.service;

/**
 * Immutable result returned by {@link ClamAvScanService}.
 * Clearly distinguishes {@link Outcome#CLEAN}, {@link Outcome#INFECTED}, and {@link Outcome#ERROR}.
 */
public record ClamAvScanResult(
        Outcome outcome,
        String signature,
        String errorMessage,
        long durationMs
) {

    public enum Outcome {
        CLEAN,
        INFECTED,
        ERROR
    }

    public static ClamAvScanResult clean(long durationMs) {
        return new ClamAvScanResult(Outcome.CLEAN, null, null, durationMs);
    }

    public static ClamAvScanResult infected(String signature, long durationMs) {
        return new ClamAvScanResult(Outcome.INFECTED, signature, null, durationMs);
    }

    public static ClamAvScanResult error(String errorMessage, long durationMs) {
        return new ClamAvScanResult(Outcome.ERROR, null, errorMessage, durationMs);
    }

    public boolean isClean() {
        return outcome == Outcome.CLEAN;
    }

    public boolean isInfected() {
        return outcome == Outcome.INFECTED;
    }

    public boolean isError() {
        return outcome == Outcome.ERROR;
    }
}
