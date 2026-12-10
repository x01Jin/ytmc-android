package com.ytmc.converter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

    @Test
    public void selectsMatchingAbiAsset() throws Exception {
        org.json.JSONArray assets = new org.json.JSONArray();
        assets.put(new org.json.JSONObject().put("name", "ytmc-v9-arm64-v8a.apk"));
        assets.put(new org.json.JSONObject().put("name", "ytmc-v9-x86_64.apk"));
        assets.put(new org.json.JSONObject().put("name", "checksums.txt"));
        org.json.JSONObject picked = UpdateService.selectAsset(assets, "x86_64");
        assertEquals("ytmc-v9-x86_64.apk", picked.getString("name"));
    }

    @Test
    public void fallsBackToUniversalThenFirst() throws Exception {
        org.json.JSONArray assets = new org.json.JSONArray();
        assets.put(new org.json.JSONObject().put("name", "ytmc-v9-arm64-v8a.apk"));
        assets.put(new org.json.JSONObject().put("name", "ytmc-v9.apk"));
        org.json.JSONObject picked = UpdateService.selectAsset(assets, "x86_64");
        assertEquals("ytmc-v9.apk", picked.getString("name"));

        org.json.JSONArray onlySized = new org.json.JSONArray();
        onlySized.put(new org.json.JSONObject().put("name", "ytmc-v9-arm64-v8a.apk"));
        assertEquals("ytmc-v9-arm64-v8a.apk",
                UpdateService.selectAsset(onlySized, "x86_64").getString("name"));
        assertEquals(null, UpdateService.selectAsset(null, "arm64-v8a"));
        assertEquals(null, UpdateService.selectAsset(new org.json.JSONArray(), "arm64-v8a"));
    }

    @Test
    public void stripsDigestPrefixAndEncodesHex() {
        assertEquals("ab12", UpdateService.stripDigestPrefix("sha256:ab12"));
        assertEquals("ab12", UpdateService.stripDigestPrefix("ab12"));
        assertEquals("", UpdateService.stripDigestPrefix(null));
        assertEquals("00ff", UpdateService.toHex(new byte[]{0, (byte) 0xff}));
    }

    @Test
    public void staleDownloadStateClearsOnceVersionReached() {
        assertTrue(UpdateService.isStaleDownloadState("installed", "0.1.5", "0.1.5"));
        assertTrue(UpdateService.isStaleDownloadState("downloaded", "0.1.4", "0.1.5"));
        assertTrue(UpdateService.isStaleDownloadState("error", "0.1.5", "0.1.6"));
        assertFalse(UpdateService.isStaleDownloadState("downloaded", "0.1.6", "0.1.5"));
        assertFalse(UpdateService.isStaleDownloadState("downloading", "0.1.5", "0.1.5"));
        assertFalse(UpdateService.isStaleDownloadState("installed", "", "0.1.5"));
        assertFalse(UpdateService.isStaleDownloadState("idle", "0.1.5", "0.1.5"));
    }

    @Test
    public void mapsRawInstallErrorsToPlainLanguage() {
        assertEquals("", UpdateService.userFacingInstallError(null));
        assertEquals("", UpdateService.userFacingInstallError(""));
        assertTrue(UpdateService.userFacingInstallError(
                "INSTALL_FAILED_ABORTED: User rejected permissions")
                .startsWith("Install was cancelled"));
        assertTrue(UpdateService.userFacingInstallError("INSTALL_FAILED_INCOMPATIBLE")
                .contains("fresh copy"));
        assertTrue(UpdateService.userFacingInstallError("INSTALL_FAILED_STORAGE")
                .contains("free space"));
        assertTrue(UpdateService.userFacingInstallError("something custom")
                .equals("something custom"));
    }
}
