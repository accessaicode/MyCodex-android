package com.mycodex.mobile.updates

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidUpdateControllerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun manualCheckTakesOverAutomaticRequestAndOpensTheCompletePrompt() {
        val scope = TestScope(StandardTestDispatcher())
        val transport = DelayedTransport(validManifest())
        val controller = controller(scope, transport)
        controller.startAutomaticCheck()
        scope.runCurrent()
        assertEquals(1, transport.requestCount)

        controller.checkManually()
        assertEquals(AndroidUpdatePhase.CheckingManual, controller.state.value.phase)
        transport.release.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(1, transport.requestCount)
        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)
        assertTrue(controller.state.value.updatePromptVisible)
    }

    @Test
    fun automaticFailureIsSilentWhileManualFailureUsesATransientMessage() {
        var now = 100L
        val scope = TestScope(StandardTestDispatcher())
        val transport = FailingTransport()
        val controller = controller(scope, transport, clock = { now })
        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.Idle, controller.state.value.phase)
        assertNull(controller.state.value.toastMessage)

        now += AndroidUpdateController.AUTOMATIC_INTERVAL_MS
        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.Idle, controller.state.value.phase)
        assertEquals("检查更新失败，请重试", controller.state.value.toastMessage?.text)
    }

    @Test
    fun upToDateManualCheckClearsStaleStateAndUsesATransientMessage() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore().apply {
            lastKnownManifestJson = String(validManifest())
            saveVerified(
                UpdatePackageIdentity(1, "MyCodex-Android-v1.0.0-c1.apk", 10, "a".repeat(64)),
                "1/MyCodex-Android-v1.0.0-c1.apk",
            )
        }
        val controller = controller(scope, ImmediateTransport(manifest(versionCode = 1)), store = store)

        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.UpToDate, controller.state.value.phase)
        assertEquals("当前已是最新版本 1.0", controller.state.value.toastMessage?.text)
        assertNull(store.lastKnownManifestJson)
        assertNull(store.loadVerified())
    }

    @Test
    fun incompatibleManualCheckUsesATransientMessage() {
        val scope = TestScope(StandardTestDispatcher())
        val controller = controller(scope, ImmediateTransport(manifest(versionCode = 2, minimumApi = 99)))

        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.Incompatible, controller.state.value.phase)
        assertEquals("当前设备不支持此版本", controller.state.value.toastMessage?.text)
    }

    @Test
    fun dueAutomaticCheckRunsAfterStartupVerifiedPackageRevalidation() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        cachedApk()
        val transport = ImmediateTransport(validManifest())
        val controller = controller(scope, transport, store = store)

        controller.startAutomaticCheck()
        assertEquals(0, transport.requestCount)
        scope.advanceUntilIdle()

        assertEquals(1, transport.requestCount)
        assertEquals(AndroidUpdatePhase.ReadyToInstall, controller.state.value.phase)
    }

    @Test
    fun availableUpdatePromptsOncePerAutomaticCheckWindowUntilInstalled() {
        var now = 1_000L
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        cachedApk()
        val transport = ImmediateTransport(validManifest())
        val controller = controller(scope, transport, clock = { now }, store = store)
        controller.setForeground(true)
        controller.setPromptAllowed(true)

        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        assertTrue(controller.state.value.updatePromptVisible)

        controller.deferPrompt()
        assertFalse(controller.state.value.updatePromptVisible)
        controller.setForeground(false)
        controller.setForeground(true)
        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        assertFalse(controller.state.value.updatePromptVisible)

        now += AndroidUpdateController.AUTOMATIC_INTERVAL_MS
        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        assertTrue(controller.state.value.updatePromptVisible)
    }

    @Test
    fun manualCheckDuringStartupRevalidationOpensPromptWithoutAnotherRequest() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        cachedApk()
        val transport = ImmediateTransport(validManifest())
        val controller = controller(scope, transport, store = store)

        controller.startAutomaticCheck()
        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(0, transport.requestCount)
        assertTrue(controller.state.value.updatePromptVisible)
    }

    @Test
    fun updateNowDownloadsVerifiesAndHandsOffWithoutASecondInstallAction() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore()
        val installer = RecordingInstaller()
        val transport = DownloadingTransport(validManifest())
        val controller = controller(scope, transport, store = store, installer = installer)
        controller.setForeground(true)
        controller.checkManually()
        scope.advanceUntilIdle()
        assertTrue(controller.state.value.updatePromptVisible)

        controller.beginUpdate()
        scope.advanceUntilIdle()

        assertEquals("state=${controller.state.value}", 1, transport.downloadCount)
        assertEquals(AndroidUpdatePhase.AwaitingInstaller, controller.state.value.phase)
        assertFalse(controller.state.value.updatePromptVisible)
        assertTrue(installer.file?.isFile == true)
        assertEquals(2L, store.loadVerified()?.first?.versionCode)
    }

    @Test
    fun authorizationReturnContinuesTheSameExplicitUpdateRequest() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        cachedApk()
        val installer = RecordingInstaller(allowed = false)
        val authorization = RecordingAuthorizationLauncher()
        val controller = controller(
            scope,
            ImmediateTransport(validManifest()),
            store = store,
            installer = installer,
            authorizationLauncher = authorization,
        )
        controller.setForeground(true)
        scope.advanceUntilIdle()
        controller.checkManually()
        controller.beginUpdate()
        scope.advanceUntilIdle()

        assertEquals("state=${controller.state.value}", AndroidUpdatePhase.InstallAuthorizationRequired, controller.state.value.phase)
        assertEquals(1, authorization.openCount)

        installer.allowed = true
        controller.refreshInstallAuthorization()
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.AwaitingInstaller, controller.state.value.phase)
        assertTrue(installer.file?.isFile == true)
    }

    @Test
    fun installerReturnRetainsVerifiedPackageAndUsesATransientMessage() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        val cached = cachedApk()
        val installer = RecordingInstaller()
        val controller = controller(scope, ImmediateTransport(validManifest()), store = store, installer = installer)
        controller.setForeground(true)
        scope.advanceUntilIdle()
        controller.checkManually()
        controller.beginUpdate()
        scope.advanceUntilIdle()

        controller.setForeground(false)
        controller.setForeground(true)
        controller.refreshInstallAuthorization()
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.ReadyToInstall, controller.state.value.phase)
        assertEquals("安装未完成，可以稍后重试", controller.state.value.toastMessage?.text)
        assertEquals("returning from the installer must not reopen it", 1, installer.installCount)
        controller.consumeToastMessage(controller.state.value.toastMessage!!.id)
        assertEquals("安装未完成，可以稍后重试", controller.state.value.lastResult)
        val reopened = controller(scope, ImmediateTransport(validManifest()), store = store)
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.ReadyToInstall, reopened.state.value.phase)
        assertEquals("安装未完成，可以稍后重试", reopened.state.value.statusText)
        assertEquals("正在校验安装包", reopened.state.value.copy(phase = AndroidUpdatePhase.Verifying).statusText)
        assertTrue(cached.isFile)
        assertEquals(2L, store.loadVerified()?.first?.versionCode)
    }

    @Test
    fun downloadFinishedInTheBackgroundOpensTheInstallerOnlyAfterReturningToTheForeground() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore()
        val installer = RecordingInstaller()
        val transport = DownloadingTransport(validManifest())
        val controller = controller(scope, transport, store = store, installer = installer)
        controller.setForeground(true)
        controller.checkManually()
        scope.advanceUntilIdle()
        controller.beginUpdate()
        controller.setForeground(false)
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.ReadyToInstall, controller.state.value.phase)
        assertEquals(0, installer.installCount)
        assertEquals(2L, store.loadVerified()?.first?.versionCode)

        controller.setForeground(true)
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.AwaitingInstaller, controller.state.value.phase)
        assertEquals(1, installer.installCount)
        assertEquals(1, transport.downloadCount)
        controller.setForeground(false)
        controller.setForeground(true)
        scope.advanceUntilIdle()
        assertEquals(1, installer.installCount)
    }

    @Test
    fun installAuthorizationIsNotOpenedFromTheBackground() {
        val scope = TestScope(StandardTestDispatcher())
        val installer = RecordingInstaller(allowed = false)
        val authorization = RecordingAuthorizationLauncher()
        val controller = controller(
            scope,
            DownloadingTransport(validManifest()),
            installer = installer,
            authorizationLauncher = authorization,
        )
        controller.setForeground(true)
        controller.checkManually()
        scope.advanceUntilIdle()
        controller.beginUpdate()
        controller.setForeground(false)
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.ReadyToInstall, controller.state.value.phase)
        assertEquals(0, authorization.openCount)

        controller.setForeground(true)
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.InstallAuthorizationRequired, controller.state.value.phase)
        assertEquals(1, authorization.openCount)
        assertEquals(0, installer.installCount)
    }

    @Test
    fun manualCheckWithAKnownUpdateFetchesTheCurrentManifest() {
        val scope = TestScope(StandardTestDispatcher())
        val transport = SequenceTransport(validManifest(), manifest(versionCode = 3))
        val controller = controller(scope, transport)
        controller.checkManually()
        scope.advanceUntilIdle()
        controller.deferPrompt()
        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)

        controller.checkManually()
        assertEquals("正在检查更新", controller.state.value.toastMessage?.text)
        scope.advanceUntilIdle()

        assertEquals(2, transport.requestCount)
        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)
        assertEquals(3L, controller.state.value.manifest?.app?.versionCode)
        assertTrue(controller.state.value.updatePromptVisible)
    }

    @Test
    fun failedRecheckKeepsTheKnownUpdate() {
        val scope = TestScope(StandardTestDispatcher())
        val transport = SequenceTransport(validManifest(), null)
        val controller = controller(scope, transport)
        controller.checkManually()
        scope.advanceUntilIdle()
        controller.deferPrompt()

        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(2, transport.requestCount)
        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)
        assertEquals(2L, controller.state.value.manifest?.app?.versionCode)
        assertEquals("检查更新失败，请重试", controller.state.value.toastMessage?.text)
        assertFalse(controller.state.value.updatePromptVisible)
    }

    @Test
    fun failedAutomaticCheckKeepsAVerifiedPackageInstallableOffline() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        cachedApk()
        val installer = RecordingInstaller()
        val controller = controller(scope, FailingTransport(), store = store, installer = installer)
        controller.setForeground(true)
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.ReadyToInstall, controller.state.value.phase)

        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        controller.setPromptAllowed(true)

        assertEquals(AndroidUpdatePhase.ReadyToInstall, controller.state.value.phase)
        assertNull(controller.state.value.toastMessage)
        assertFalse("a failed automatic check stays silent", controller.state.value.updatePromptVisible)
        controller.checkManually()
        assertTrue(controller.state.value.updatePromptVisible)
        controller.beginUpdate()
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.AwaitingInstaller, controller.state.value.phase)
        assertEquals(1, installer.installCount)
    }

    @Test
    fun buildsWithoutAManifestUrlDoNotCheckForUpdates() {
        val scope = TestScope(StandardTestDispatcher())
        val transport = ImmediateTransport(validManifest())
        val controller = controller(scope, transport, manifestUrl = "")

        controller.startAutomaticCheck()
        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(0, transport.requestCount)
        assertEquals("开发版本不提供在线更新", controller.state.value.toastMessage?.text)
    }

    @Test
    fun failedAutomaticCheckDoesNotPromptForTheRetainedUpdate() {
        var now = 1_000L
        val scope = TestScope(StandardTestDispatcher())
        val transport = SequenceTransport(validManifest(), null)
        val controller = controller(scope, transport, clock = { now })
        controller.setForeground(true)
        controller.setPromptAllowed(true)
        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        assertTrue(controller.state.value.updatePromptVisible)
        controller.deferPrompt()

        now += AndroidUpdateController.AUTOMATIC_INTERVAL_MS
        controller.startAutomaticCheck()
        scope.advanceUntilIdle()
        controller.setPromptAllowed(true)
        controller.setForeground(false)
        controller.setForeground(true)

        assertEquals(2, transport.requestCount)
        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)
        assertFalse(controller.state.value.updatePromptVisible)
        assertNull(controller.state.value.toastMessage)
    }

    @Test
    fun deferredHandoffSurvivesProcessDeathAndResumesInTheForeground() {
        listOf(true, false).forEach { foregroundDuringRestore ->
            val root = temporary.newFolder()
            val scope = TestScope(StandardTestDispatcher())
            val store = MemoryStore()
            val first = controller(scope, DownloadingTransport(validManifest()), store = store, context = TestContext(root))
            first.setForeground(true)
            first.checkManually()
            scope.advanceUntilIdle()
            first.beginUpdate()
            first.setForeground(false)
            scope.advanceUntilIdle()
            assertEquals(AndroidUpdatePhase.ReadyToInstall, first.state.value.phase)
            assertEquals(2L, store.loadHandoffRequest()?.identity?.versionCode)

            // The process dies in the background; a new controller restores from the same store and cache.
            val installer = RecordingInstaller()
            val reopened = controller(
                scope,
                ImmediateTransport(validManifest()),
                store = store,
                installer = installer,
                context = TestContext(root),
            )
            if (foregroundDuringRestore) reopened.setForeground(true)
            scope.advanceUntilIdle()
            if (!foregroundDuringRestore) {
                assertEquals(AndroidUpdatePhase.ReadyToInstall, reopened.state.value.phase)
                assertEquals("no activity start from the background", 0, installer.installCount)
                reopened.setForeground(true)
                scope.advanceUntilIdle()
            }

            assertEquals("foregroundDuringRestore=$foregroundDuringRestore", AndroidUpdatePhase.AwaitingInstaller, reopened.state.value.phase)
            assertEquals(1, installer.installCount)
            assertNull(store.loadHandoffRequest())
            reopened.setForeground(false)
            reopened.setForeground(true)
            scope.advanceUntilIdle()
            assertEquals(1, installer.installCount)
        }
    }

    @Test
    fun handoffRequestIsDroppedWhenTheCachedPackageFailsVerification() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore().apply { saveHandoffRequest(UpdateHandoffRequest(requireNotNull(loadVerified()).first, 1_000L)) }
        cachedApk()
        val installer = RecordingInstaller()
        val controller = controller(
            scope,
            ImmediateTransport(validManifest()),
            store = store,
            installer = installer,
            verification = { ApkVerificationResult.Invalid("sha256") },
        )
        controller.setForeground(true)
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)
        assertNull(store.loadHandoffRequest())
        assertEquals(0, installer.installCount)
    }

    @Test
    fun verificationFailureToastIsNotReplacedByAManualCheckMadeDuringStartup() {
        val scope = TestScope(StandardTestDispatcher())
        val store = verifiedStore()
        cachedApk()
        val transport = DelayedTransport(validManifest())
        val controller = controller(
            scope,
            transport,
            store = store,
            verification = { ApkVerificationResult.Invalid("sha256") },
        )

        controller.checkManually()
        scope.advanceUntilIdle()

        assertEquals(1, transport.requestCount)
        assertEquals(AndroidUpdatePhase.CheckingManual, controller.state.value.phase)
        assertEquals("更新包验证失败，请重新更新", controller.state.value.toastMessage?.text)

        transport.release.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.UpdateAvailable, controller.state.value.phase)
        assertTrue(controller.state.value.updatePromptVisible)
    }

    @Test
    fun waitingHandoffContinuesWhenACheckFinishesInsteadOfShowingThePrompt() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore()
        deferHandoffInTheBackground(scope, store)
        val installer = RecordingInstaller()
        val transport = DelayedTransport(validManifest())
        val reopened = controller(scope, transport, store = store, installer = installer)

        // The user leaves before startup re-validation ends, so the due automatic check starts in the background.
        reopened.startAutomaticCheck()
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.CheckingAutomatic, reopened.state.value.phase)
        assertEquals(1, transport.requestCount)
        reopened.setForeground(true)
        reopened.setPromptAllowed(true)
        assertEquals(0, installer.installCount)

        transport.release.complete(Unit)
        scope.advanceUntilIdle()

        assertFalse("no automatic dialog for a request already confirmed", reopened.state.value.updatePromptVisible)
        assertEquals(AndroidUpdatePhase.AwaitingInstaller, reopened.state.value.phase)
        assertEquals(1, installer.installCount)
        assertNull(store.loadHandoffRequest())
        reopened.setForeground(false)
        reopened.setForeground(true)
        scope.advanceUntilIdle()
        assertEquals(1, installer.installCount)
    }

    @Test
    fun choosingLaterCancelsAWaitingHandoff() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore()
        deferHandoffInTheBackground(scope, store)
        val installer = RecordingInstaller()
        val reopened = controller(scope, ImmediateTransport(validManifest()), store = store, installer = installer)
        scope.advanceUntilIdle()
        reopened.checkManually()
        assertTrue(reopened.state.value.updatePromptVisible)

        reopened.deferPrompt()
        reopened.setForeground(true)
        scope.advanceUntilIdle()

        assertNull(store.loadHandoffRequest())
        assertEquals(0, installer.installCount)
        assertEquals(AndroidUpdatePhase.ReadyToInstall, reopened.state.value.phase)
    }

    @Test
    fun handoffRequestExpiresAfterOneAutomaticCheckInterval() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore()
        deferHandoffInTheBackground(scope, store)
        val installer = RecordingInstaller()
        val reopened = controller(
            scope,
            ImmediateTransport(validManifest()),
            clock = { 1_000L + AndroidUpdateController.HANDOFF_REQUEST_TTL_MS },
            store = store,
            installer = installer,
        )
        scope.advanceUntilIdle()
        reopened.setForeground(true)
        scope.advanceUntilIdle()

        assertEquals(0, installer.installCount)
        assertNull(store.loadHandoffRequest())
        assertEquals(AndroidUpdatePhase.ReadyToInstall, reopened.state.value.phase)
    }

    @Test
    fun purgedPackageAfterProcessDeathTellsTheUserToUpdateAgain() {
        val scope = TestScope(StandardTestDispatcher())
        val store = MemoryStore()
        deferHandoffInTheBackground(scope, store)
        File(temporary.root, "updates").deleteRecursively()
        val installer = RecordingInstaller()
        val reopened = controller(scope, ImmediateTransport(validManifest()), store = store, installer = installer)
        scope.advanceUntilIdle()

        reopened.setForeground(true)
        scope.advanceUntilIdle()

        assertEquals(AndroidUpdatePhase.UpdateAvailable, reopened.state.value.phase)
        assertEquals("更新包已被清理，请重新更新", reopened.state.value.toastMessage?.text)
        assertNull(store.loadHandoffRequest())
        assertNull(store.loadVerified())
        assertEquals(0, installer.installCount)
    }

    @Test
    fun consumingOldToastDoesNotClearANewerMessage() {
        val scope = TestScope(StandardTestDispatcher())
        val controller = controller(scope, FailingTransport())
        controller.checkManually()
        val first = controller.state.value.toastMessage ?: error("missing first toast")
        scope.advanceUntilIdle()
        val second = controller.state.value.toastMessage ?: error("missing second toast")

        controller.consumeToastMessage(first.id)

        assertEquals(second, controller.state.value.toastMessage)
    }

    private fun controller(
        scope: TestScope,
        transport: UpdateHttpTransport,
        clock: () -> Long = { 1_000L },
        store: MemoryStore = MemoryStore(),
        installer: UpdatePackageInstaller = RecordingInstaller(),
        authorizationLauncher: UpdateInstallAuthorizationLauncher = RecordingAuthorizationLauncher(),
        context: Context = TestContext(temporary.root),
        manifestUrl: String = "https://api.gitcode.com/manifest",
        verification: () -> ApkVerificationResult = { ApkVerificationResult.Valid },
    ): AndroidUpdateController = AndroidUpdateController(
        context = context,
        scope = scope,
        manifestUrl = manifestUrl,
        store = store,
        inspector = object : UpdateApkInspector {
            override fun installedVersion() = InstalledAppVersion(1, "1.0", 26)
            override fun verify(file: File, manifest: AndroidUpdateManifest) = verification()
        },
        transport = transport,
        clock = clock,
        installer = installer,
        authorizationLauncher = authorizationLauncher,
        deviceApi = 36,
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
    )

    /** "立即更新" in the foreground, then the download finishes while the app is in the background. */
    private fun deferHandoffInTheBackground(scope: TestScope, store: MemoryStore, root: File = temporary.root) {
        val first = controller(scope, DownloadingTransport(validManifest()), store = store, context = TestContext(root))
        first.setForeground(true)
        first.checkManually()
        scope.advanceUntilIdle()
        first.beginUpdate()
        first.setForeground(false)
        scope.advanceUntilIdle()
        assertEquals(AndroidUpdatePhase.ReadyToInstall, first.state.value.phase)
        assertEquals(UpdateHandoffRequest(requireNotNull(store.loadVerified()).first, 1_000L), store.loadHandoffRequest())
    }

    private fun verifiedStore() = MemoryStore().apply {
        lastKnownManifestJson = String(validManifest())
        saveVerified(
            UpdatePackageIdentity(2, "MyCodex-Android-v1.1.0-c2.apk", 10, "a".repeat(64)),
            "2/MyCodex-Android-v1.1.0-c2.apk",
        )
    }

    private fun cachedApk() = File(temporary.root, "updates/2/MyCodex-Android-v1.1.0-c2.apk").apply {
        requireNotNull(parentFile).mkdirs()
        writeBytes(ByteArray(10))
    }

    private class TestContext(private val root: File) : ContextWrapper(null) {
        override fun getCacheDir(): File = root
        override fun getPackageName(): String = UPDATE_APPLICATION_ID
        override fun getApplicationContext(): Context = this
    }

    private class DelayedTransport(private val manifest: ByteArray) : UpdateHttpTransport {
        var requestCount = 0
        val release = CompletableDeferred<Unit>()
        override suspend fun get(url: URI): UpdateHttpResponse {
            requestCount += 1
            release.await()
            return UpdateHttpResponse(200, url, manifest)
        }
        override suspend fun downloadTo(
            url: URI,
            destination: File,
            maximumBytes: Long,
            onProgress: (Long) -> Unit,
        ): UpdateDownloadResponse {
            error("not used")
        }
    }

    private class FailingTransport : UpdateHttpTransport {
        var requestCount = 0
        override suspend fun get(url: URI): UpdateHttpResponse {
            requestCount += 1
            throw java.io.IOException("offline")
        }
        override suspend fun downloadTo(url: URI, destination: File, maximumBytes: Long, onProgress: (Long) -> Unit) =
            error("not used")
    }

    private open class ImmediateTransport(private val manifest: ByteArray) : UpdateHttpTransport {
        var requestCount = 0
        override suspend fun get(url: URI): UpdateHttpResponse {
            requestCount += 1
            return UpdateHttpResponse(200, url, manifest)
        }
        override suspend fun downloadTo(
            url: URI,
            destination: File,
            maximumBytes: Long,
            onProgress: (Long) -> Unit,
        ): UpdateDownloadResponse {
            error("not used")
        }
    }

    /** Returns each manifest in turn; a null entry fails that request. */
    private class SequenceTransport(private vararg val manifests: ByteArray?) : UpdateHttpTransport {
        var requestCount = 0
        override suspend fun get(url: URI): UpdateHttpResponse {
            val manifest = manifests[minOf(requestCount, manifests.lastIndex)]
            requestCount += 1
            return UpdateHttpResponse(200, url, manifest ?: throw java.io.IOException("offline"))
        }
        override suspend fun downloadTo(url: URI, destination: File, maximumBytes: Long, onProgress: (Long) -> Unit) =
            error("not used")
    }

    private class DownloadingTransport(manifest: ByteArray) : ImmediateTransport(manifest) {
        var downloadCount = 0
        override suspend fun downloadTo(
            url: URI,
            destination: File,
            maximumBytes: Long,
            onProgress: (Long) -> Unit,
        ): UpdateDownloadResponse {
            downloadCount += 1
            destination.writeBytes(ByteArray(10))
            onProgress(10)
            return UpdateDownloadResponse(200, url, 10)
        }
    }

    private class MemoryStore : UpdateStateStore {
        override var lastAutomaticCheckAttemptAt: Long? = null
        override var lastPromptedVersionCode: Long? = null
        override var lastPromptedAttemptWindow: Long? = null
        override var lastKnownManifestJson: String? = null
        private val results = mutableMapOf<Long, String?>()
        override fun lastResult(versionCode: Long) = results[versionCode]
        override fun saveResult(versionCode: Long, message: String?) { results[versionCode] = message }
        private var verified: Pair<UpdatePackageIdentity, String>? = null
        override fun saveVerified(identity: UpdatePackageIdentity, relativePath: String) { verified = identity to relativePath }
        override fun loadVerified() = verified
        override fun clearVerified() { verified = null }
        private var handoffRequest: UpdateHandoffRequest? = null
        override fun saveHandoffRequest(request: UpdateHandoffRequest) { handoffRequest = request }
        override fun loadHandoffRequest() = handoffRequest
        override fun clearHandoffRequest() { handoffRequest = null }
    }

    private class RecordingInstaller(var allowed: Boolean = true) : UpdatePackageInstaller {
        var file: File? = null
        var installCount = 0
        override fun canRequestPackageInstalls() = allowed
        override fun install(file: File) {
            this.file = file
            installCount += 1
        }
    }

    private class RecordingAuthorizationLauncher : UpdateInstallAuthorizationLauncher {
        var openCount = 0
        override fun open() {
            openCount += 1
        }
    }

    private fun validManifest(): ByteArray = manifest(2)

    private fun manifest(versionCode: Int, minimumApi: Int = 26): ByteArray = """{"schemaVersion":"1","channel":"stable","generatedAt":"2026-08-07T00:00:00Z","packageBaseUrl":"https://api.gitcode.com/api/v5/repos/gcw_SpGZ48lW/mycodex-updates/releases/android-v1.1.0-c$versionCode/attach_files/","app":{"applicationId":"com.mycodex.mobile","versionCode":$versionCode,"versionName":"1.1.$versionCode","minimumAndroidApi":$minimumApi,"releaseDate":"2026-08-07","releaseNotes":{"zh-CN":"说明"},"asset":{"url":"MyCodex-Android-v1.1.0-c$versionCode.apk/download","fileName":"MyCodex-Android-v1.1.0-c$versionCode.apk","sha256":"${"a".repeat(64)}","size":10}}}""".toByteArray()
}
