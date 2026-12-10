package com.ytmc.converter;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CoreUpdateThrottleTest {

    private static final long HOUR = 3600000L;
    private static final long DAY = 86400000L;
    private static final long NOW = 1800000000000L;

    @Test
    public void attemptsWhenNothingRecorded() {
        assertTrue(MainActivity.shouldAttemptCoreUpdate(NOW, 0, 0));
    }

    @Test
    public void skipsWhileSuccessIsFresh() {
        assertFalse(MainActivity.shouldAttemptCoreUpdate(NOW, NOW - DAY, NOW - HOUR));
        assertFalse(MainActivity.shouldAttemptCoreUpdate(NOW, 0, NOW - DAY + 1));
    }

    @Test
    public void failedAttemptRetriesAfterOneHourNotOneDay() {
        long failedAttempt = NOW - 2 * HOUR;
        assertTrue(MainActivity.shouldAttemptCoreUpdate(NOW, failedAttempt, 0));
        assertFalse(MainActivity.shouldAttemptCoreUpdate(NOW, NOW - HOUR / 2, 0));
    }

    @Test
    public void oldSuccessAloneDoesNotBlockRetryAfterFailure() {
        long success = NOW - 2 * DAY;
        long failedAttempt = NOW - 2 * HOUR;
        assertTrue(MainActivity.shouldAttemptCoreUpdate(NOW, failedAttempt, success));
    }

    @Test
    public void detectsSignInChallenges() {
        assertTrue(ConversionService.isSignInChallenge(
                "ERROR: Sign in to confirm you're not a bot"));
        assertTrue(ConversionService.isSignInChallenge("HTTP Error 403: Forbidden"));
        assertTrue(ConversionService.isSignInChallenge("login_required"));
        assertTrue(ConversionService.isSignInChallenge(
                "cookies-from-browser required"));
    }

    @Test
    public void ignoresOrdinaryErrors() {
        assertFalse(ConversionService.isSignInChallenge(null));
        assertFalse(ConversionService.isSignInChallenge(""));
        assertFalse(ConversionService.isSignInChallenge("Video unavailable"));
        assertFalse(ConversionService.isSignInChallenge("Connection reset by peer"));
    }
}
