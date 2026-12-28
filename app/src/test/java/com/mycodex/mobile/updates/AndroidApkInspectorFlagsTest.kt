package com.mycodex.mobile.updates

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidApkInspectorFlagsTest {
    @Test
    fun android8ArchivesUseLegacySignatures() {
        assertEquals(GET_SIGNATURES, archiveSigningFlags(26))
        assertEquals(GET_SIGNATURES, archiveSigningFlags(27))
    }

    @Test
    fun android9And10ArchivesRequestLegacySignaturesSoSigningInfoIsCollected() {
        // AOSP P/Q getPackageArchiveInfo only collects certificates when GET_SIGNATURES is set.
        assertEquals(GET_SIGNING_CERTIFICATES or GET_SIGNATURES, archiveSigningFlags(28))
        assertEquals(GET_SIGNING_CERTIFICATES or GET_SIGNATURES, archiveSigningFlags(29))
    }

    @Test
    fun android11AndLaterArchivesUseSigningCertificatesOnly() {
        assertEquals(GET_SIGNING_CERTIFICATES, archiveSigningFlags(30))
        assertEquals(GET_SIGNING_CERTIFICATES, archiveSigningFlags(36))
    }

    @Test
    fun installedPackageUsesSigningCertificatesFromAndroid9() {
        assertEquals(GET_SIGNATURES, installedSigningFlags(26))
        assertEquals(GET_SIGNATURES, installedSigningFlags(27))
        assertEquals(GET_SIGNING_CERTIFICATES, installedSigningFlags(28))
        assertEquals(GET_SIGNING_CERTIFICATES, installedSigningFlags(29))
        assertEquals(GET_SIGNING_CERTIFICATES, installedSigningFlags(36))
    }

    private companion object {
        // Platform values of PackageManager.GET_SIGNATURES and PackageManager.GET_SIGNING_CERTIFICATES.
        const val GET_SIGNATURES = 0x00000040
        const val GET_SIGNING_CERTIFICATES = 0x08000000
    }
}
