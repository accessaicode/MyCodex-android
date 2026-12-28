package com.mycodex.mobile.updates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

class AndroidUpdateReleaseToolsContractTest {
    @Test
    fun releaseVersionIsCentralizedAndNeverReturnsBelowBootstrap() {
        val properties = Properties().apply {
            File(root(), "version.properties").inputStream().use(::load)
        }
        assertTrue(properties.getProperty("VERSION_CODE").toInt() >= 2)
        assertTrue(properties.getProperty("VERSION_NAME").isNotBlank())
        val gradle = File(root(), "app/build.gradle.kts").readText()
        assertTrue(gradle.contains("versionProperties.getProperty(\"VERSION_CODE\")"))
        assertTrue(gradle.contains("versionProperties.getProperty(\"VERSION_NAME\")"))
        assertTrue(gradle.contains("updates-android-stable/attach_files/android-stable.json/download"))
        assertFalse(gradle.contains("myCodexUpdateChannel"))
        assertFalse(gradle.contains("updates-android-test"))
        assertFalse(gradle.contains("versionCode = 1"))
        assertFalse("debug builds must not have a second update URL property", gradle.contains("mycodexDevUpdateUrl"))
        assertTrue(gradle.contains("resValue(\"string\", \"update_manifest_url\", \"\")"))
    }

    @Test
    fun releaseBuildsRequireTheProductionCloudOriginUnlessExplicitlyOverridden() {
        val gradle = File(root(), "app/build.gradle.kts").readText()
        assertTrue(gradle.contains("val productionCloudApiOrigin = \"https://api.mycodex.zdyi.net\""))
        assertTrue(gradle.contains("providers.gradleProperty(\"mycodexAllowNonProductionApiOrigin\")"))
        assertTrue(gradle.contains("resValue(\"string\", \"cloud_api_origin\", releaseCloudApiOrigin)"))
        assertTrue(gradle.contains("tasks.named { it == \"preReleaseBuild\" }.configureEach { dependsOn(verifyReleaseCloudApiOrigin) }"))
        assertTrue(gradle.contains("throw GradleException("))

        val generator = File(root(), "tools/update/New-MyCodexAndroidUpdateManifest.ps1").readText()
        assertTrue(generator.contains("\$productionCloudOrigin = \"https://api.mycodex.zdyi.net\""))
        assertTrue(generator.contains("[switch]\$AllowNonProductionCloudOrigin"))
        assertTrue(generator.contains("if (-not \$AllowNonProductionCloudOrigin)"))
        val publisher = File(root(), "tools/gitcode/Publish-GitCodeAndroidRelease.ps1").readText()
        assertTrue(publisher.contains("-PmycodexAllowNonProductionApiOrigin=true"))
        assertTrue(publisher.contains("-AllowNonProductionCloudOrigin:\$AllowNonProductionCloudOrigin"))
    }

    @Test
    fun stableReleasesRequireTheExpectedSigningCertificate() {
        val generator = File(root(), "tools/update/New-MyCodexAndroidUpdateManifest.ps1").readText()
        assertTrue(generator.contains("[string]\$ExpectedCertificateSha256"))
        assertTrue(generator.contains("\$env:MYCODEX_ANDROID_RELEASE_CERT_SHA256"))
        // The registered official certificate is pinned; a supplied value can only confirm it, never replace it.
        val official = "\$officialCertificateSha256 = \"a676faf63c3216406bab7727cbb82a6cd1e72b247496c99e5d2ad31623fff855\""
        assertTrue(generator.contains(official))
        assertTrue(generator.contains("does not match the registered official release certificate"))
        assertTrue(generator.contains("APK signing certificate does not match the expected official release certificate SHA-256"))
        assertTrue(generator.indexOf("APK signing certificate does not match") < generator.indexOf("WriteAllText"))
        val publisher = File(root(), "tools/gitcode/Publish-GitCodeAndroidRelease.ps1").readText()
        assertTrue(publisher.contains("-ExpectedCertificateSha256 \$ExpectedCertificateSha256"))
        assertTrue(publisher.contains("\$env:MYCODEX_ANDROID_RELEASE_CERT_SHA256"))
        assertTrue(publisher.contains(official))
        assertTrue(publisher.contains("does not match the registered official release certificate"))
    }

    @Test
    fun publisherRequiresAStrictlyHigherVersionCodeBeforePublishing() {
        val script = File(root(), "tools/gitcode/Publish-GitCodeAndroidRelease.ps1").readText()
        val firstPublication = script.indexOf("New-Release \$releaseTag")
        val tagCheck = script.lastIndexOf("\nAssert-VersionCodeIsUnpublished")
        val liveCheck = script.indexOf("\$alreadyLive = Test-LiveStableManifest")
        assertTrue(script.contains("refs/tags/android-v*"))
        assertTrue(script.contains("increase versionCode"))
        assertTrue(script.contains("if (\$liveCode -gt \$versionCode)"))
        assertTrue(tagCheck in 0 until firstPublication)
        assertTrue(liveCheck in 0 until firstPublication)
    }

    @Test
    fun askPassAnswersTheUsernamePromptWithTheAccountName() {
        val script = File(root(), "tools/gitcode/Publish-GitCodeAndroidRelease.ps1").readText()
        assertFalse(script.contains("%1==Username"))
        assertTrue(script.contains("set \"MYCODEX_ASKPASS_PROMPT=%~1\""))
        assertTrue(script.contains("if /I \"%MYCODEX_ASKPASS_PROMPT:~0,8%\"==\"Username\" (echo gcw_SpGZ48lW)"))
    }

    @Test
    fun publisherHasPrepareOnlyAndImmutablePointerLastGuards() {
        val script = File(root(), "tools/gitcode/Publish-GitCodeAndroidRelease.ps1").readText()
        val prepareReturn = script.indexOf("if (\$PrepareOnly)")
        val firstPublication = script.indexOf("New-Release \$releaseTag")
        val pointerPublication = script.indexOf("New-Release \$pointerTag")
        assertTrue(prepareReturn in 0 until firstPublication)
        assertTrue(firstPublication in 0 until pointerPublication)
        assertTrue(script.contains("assembleRelease"))
        assertTrue(script.contains("updates-android-stable"))
        assertFalse(script.contains("ReusePublishedApk"))
        assertFalse(script.contains("updates-android-test"))
        assertFalse(script.contains("[ValidateSet(\"stable\", \"test\")]"))
        assertTrue(script.contains("if (\$releaseExists)"))
        assertTrue(script.contains("Confirm-PublicAsset \$publicApk \$versionedApk"))
        assertTrue(script.contains("has a gitcode remote"))
        assertTrue(script.contains("Unable to request GitCode asset upload authorization"))
        assertTrue(script.contains("VERSION_NAME is not safe for Android release naming"))
        assertTrue(script.contains("^[A-Za-z0-9._-]+$"))
        assertFalse(script.contains("throw \$_"))
        assertFalse(script.contains("E:\\MyCodex\\"))
        assertFalse(script.contains("E:\\MyCodex-relay\\"))
    }

    @Test
    fun manifestGeneratorRequiresSignatureAndCrossChecksApkVersion() {
        val script = File(root(), "tools/update/New-MyCodexAndroidUpdateManifest.ps1").readText()
        assertTrue(script.contains("apksigner verify --print-certs"))
        assertTrue(script.contains("APK version does not match version.properties"))
        assertTrue(script.contains("Get-FileHash"))
        assertTrue(script.contains("UTF8Encoding]::new(\$false)"))
        assertTrue(script.contains("APK stable manifest URL is invalid"))
        assertFalse(script.contains("update_channel"))
        assertFalse(script.contains("[ValidateSet(\"stable\", \"test\")]"))
        assertTrue(script.contains("VERSION_NAME is not safe for Android release naming"))
        assertTrue(script.contains("^[A-Za-z0-9._-]+$"))
    }

    private fun root(): File {
        var directory = File(System.getProperty("user.dir") ?: error("user.dir is unavailable")).canonicalFile
        while (!File(directory, "settings.gradle.kts").isFile) {
            directory = directory.parentFile ?: error("Project root was not found")
        }
        return directory
    }
}
