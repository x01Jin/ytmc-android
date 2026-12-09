package com.ytmc.converter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UpdateServiceTest {

    @Test
    public void equalVersionsCompareZero() {
        assertEquals(0, UpdateService.compareVersions("0.1.0", "0.1.0"));
        assertEquals(0, UpdateService.compareVersions("1.2", "1.2.0"));
        assertEquals(0, UpdateService.compareVersions("2.0.0", "2.0"));
    }

    @Test
    public void newerMinorAndPatchWin() {
        assertTrue(UpdateService.compareVersions("0.2.0", "0.1.9") > 0);
        assertTrue(UpdateService.compareVersions("0.1.1", "0.1.0") > 0);
        assertTrue(UpdateService.compareVersions("1.0.0", "0.9.9") > 0);
        assertTrue(UpdateService.compareVersions("0.1.0", "0.2.0") < 0);
    }

    @Test
    public void comparesNumericallyNotLexicographically() {
        assertTrue(UpdateService.compareVersions("0.10.0", "0.9.9") > 0);
        assertTrue(UpdateService.compareVersions("10.0.0", "9.0.0") > 0);
    }

    @Test
    public void ignoresNonNumericSuffixes() {
        assertEquals(0, UpdateService.compareVersions("1.2-beta", "1.2"));
        assertTrue(UpdateService.compareVersions("1.2.1-rc1", "1.2.0") > 0);
    }
}
