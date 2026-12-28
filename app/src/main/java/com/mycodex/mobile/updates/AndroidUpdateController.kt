package com.mycodex.mobile.updates

import android.content.Context
import android.os.Build
import com.mycodex.mobile.diagnostics.MobileDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.URI

internal class AndroidUpdateController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val manifestUrl: String,
    private val store: UpdateStateStore = AndroidUpdateStore(context),
    private val inspector: UpdateApkInspector = AndroidApkInspector(context),
    transport: UpdateHttpTransport = OkHttpUpdateTransport(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val installer: UpdatePackageInstaller = AndroidPackageInstaller(context),
    private val authorizationLauncher: UpdateInstallAuthorizationLauncher = AndroidInstallAuthorizationLauncher(context),
    private val deviceApi: Int = Build.VERSION.SDK_INT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val parser = AndroidUpdateManifestParser()
    private val cacheRoot = File(context.cacheDir, "updates")
    private val repository = AndroidUpdateRepository(URI(manifestUrl), parser, transport, cacheRoot, ioDispatcher)
    private val _state = MutableStateFlow(
        inspector.installedVersion().let { AndroidUpdateUiState(installed = it, lastResult = store.lastResult(it.versionCode)) },
    )
    val state: StateFlow<AndroidUpdateUiState> = _state.asStateFlow()
    private var operation: Job? = null
    private var activeCheckOrigin: UpdateCheckOrigin? = null
    private var foreground = false
    private var promptAllowed = false
    private var restoringVerifiedPackage = false
    private var pendingAutomaticCheck = false
    private var pendingManualPrompt = false
    private var nextToastId = 1L

    init {
        repository.cleanPartialFiles()
        restorePersistedState()
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (value) resumeRequestedHandoff()
        maybeShowUpdatePrompt()
    }

    fun setPromptAllowed(value: Boolean) {
        promptAllowed = value
        if (value) maybeShowUpdatePrompt()
    }

    fun startAutomaticCheck() {
        if (manifestUrl.isEmpty()) return
        val now = clock()
        val last = store.lastAutomaticCheckAttemptAt
        if (!automaticCheckDue(now, last)) return
        if (operation?.isActive == true) {
            if (restoringVerifiedPackage) pendingAutomaticCheck = true
            return
        }
        startCheck(UpdateCheckOrigin.Automatic, now)
    }

    fun checkManually() {
        if (manifestUrl.isEmpty()) { recordResult("开发版本不提供在线更新"); return }
        if (restoringVerifiedPackage) {
            pendingAutomaticCheck = false
            pendingManualPrompt = true
            return
        }
        when (_state.value.phase) {
            AndroidUpdatePhase.CheckingAutomatic -> {
                activeCheckOrigin = UpdateCheckOrigin.Manual
                update { it.copy(phase = AndroidUpdatePhase.CheckingManual) }
                showToast("正在检查更新")
            }
            AndroidUpdatePhase.CheckingManual -> Unit
            AndroidUpdatePhase.Downloading,
            AndroidUpdatePhase.Verifying,
            AndroidUpdatePhase.PreparingInstallationHandoff,
            AndroidUpdatePhase.AwaitingInstaller,
            -> showToast("更新正在处理中")
            AndroidUpdatePhase.ReadyToInstall,
            AndroidUpdatePhase.InstallAuthorizationRequired,
            -> showAvailablePrompt()
            else -> {
                showToast("正在检查更新")
                startCheck(UpdateCheckOrigin.Manual, clock())
            }
        }
    }

    fun consumeToastMessage(id: Long) {
        update { current ->
            if (current.toastMessage?.id == id) current.copy(toastMessage = null) else current
        }
    }

    fun deferPrompt() {
        markPromptHandled()
        store.clearHandoffRequest()
        update { it.copy(updatePromptVisible = false) }
    }

    fun beginUpdate() {
        markPromptHandled()
        update { it.copy(updatePromptVisible = false) }
        if (operation?.isActive == true) return
        val manifest = _state.value.manifest ?: return
        store.saveResult(_state.value.installed.versionCode, null)
        update { it.copy(lastResult = null) }
        val cached = cachedFileFor(manifest.identity)
        if (cached != null) {
            verifyCachedAndHandOff(cached, manifest)
        } else {
            downloadAndHandOff(manifest)
        }
    }

    fun refreshInstallAuthorization() {
        refreshInstallationHandoff()
        if (_state.value.phase != AndroidUpdatePhase.InstallAuthorizationRequired) return
        if (installer.canRequestPackageInstalls()) {
            val manifest = _state.value.manifest ?: return
            val cached = cachedFileFor(manifest.identity)
            if (cached != null) {
                verifyCachedAndHandOff(cached, manifest)
            } else {
                update { it.copy(phase = AndroidUpdatePhase.UpdateAvailable) }
                recordResult("更新包已被清理，请重新更新")
            }
        } else {
            update { it.copy(phase = AndroidUpdatePhase.ReadyToInstall) }
            recordResult("未允许安装更新，可以稍后重试")
        }
    }

    private fun downloadAndHandOff(manifest: AndroidUpdateManifest) {
        operation = scope.launch {
            update { it.copy(phase = AndroidUpdatePhase.Downloading) }
            showToast("正在下载更新，完成后将打开安装程序")
            var part: File? = null
            try {
                part = repository.download(manifest) { _, _ -> }
                update { it.copy(phase = AndroidUpdatePhase.Verifying) }
                val verification = try {
                    withContext(ioDispatcher) { inspector.verify(part, manifest) }
                } catch (error: Exception) {
                    ApkVerificationResult.Invalid(error.safeCategory())
                }
                when (val result = verification) {
                    ApkVerificationResult.Valid -> {
                        val final = repository.promote(part, manifest)
                        store.saveVerified(manifest.identity, final.relativeTo(cacheRoot).path)
                        handOffVerifiedPackage(final, manifest)
                    }
                    is ApkVerificationResult.Invalid -> verificationFailed(part, result.category)
                }
            } catch (cancelled: CancellationException) {
                repository.deleteCached(part)
                update { it.copy(phase = AndroidUpdatePhase.UpdateAvailable) }
                throw cancelled
            } catch (error: Exception) {
                repository.deleteCached(part)
                MobileDiagnostics.warn("Update", "download_failed category=${error.safeCategory()}")
                update { it.copy(phase = AndroidUpdatePhase.UpdateAvailable) }
                recordResult("下载更新失败，请重试")
            } finally {
                operation = null
            }
        }
    }

    private fun verifyCachedAndHandOff(file: File, manifest: AndroidUpdateManifest) {
        if (operation?.isActive == true) return
        operation = scope.launch {
            update { it.copy(phase = AndroidUpdatePhase.Verifying) }
            val verification = try {
                withContext(ioDispatcher) { inspector.verify(file, manifest) }
            } catch (error: Exception) {
                ApkVerificationResult.Invalid(error.safeCategory())
            }
            when (verification) {
                ApkVerificationResult.Valid -> handOffVerifiedPackage(file, manifest)
                is ApkVerificationResult.Invalid -> verificationFailed(file, verification.category)
            }
            operation = null
        }
    }

    private fun handOffVerifiedPackage(file: File, manifest: AndroidUpdateManifest) {
        if (!foreground) {
            // Android 10+ silently drops activity starts from the background. Keep the verified package and continue
            // this explicit request (re-verify, authorize, hand off) when the app is in the foreground again. The
            // request is persisted so that it also survives the process being killed while in the background.
            store.saveHandoffRequest(UpdateHandoffRequest(manifest.identity, clock()))
            update { it.copy(phase = AndroidUpdatePhase.ReadyToInstall) }
            return
        }
        store.clearHandoffRequest()
        if (!installer.canRequestPackageInstalls()) {
            update { it.copy(phase = AndroidUpdatePhase.InstallAuthorizationRequired) }
            openInstallAuthorization()
            return
        }
        update { it.copy(phase = AndroidUpdatePhase.PreparingInstallationHandoff) }
        try {
            installer.install(file)
            update { it.copy(phase = AndroidUpdatePhase.AwaitingInstaller) }
        } catch (error: Exception) {
            MobileDiagnostics.warn("Update", "install_handoff_failed category=${error.safeCategory()}")
            update { it.copy(phase = AndroidUpdatePhase.ReadyToInstall) }
            recordResult("无法打开安装程序，请稍后重试")
        }
    }

    /**
     * Continues an explicit "立即更新" request that was deferred because the app was in the background. It runs on
     * the first foreground moment without another update operation: [setForeground], the end of startup
     * re-validation and the end of a check all call it. A request is used at most once and expires after one
     * automatic-check interval. Returns whether the request produced a result (hand-off started or a message shown).
     */
    private fun resumeRequestedHandoff(): Boolean {
        val requested = store.loadHandoffRequest() ?: return false
        if (!foreground || restoringVerifiedPackage || operation?.isActive == true) return false
        store.clearHandoffRequest()
        val manifest = _state.value.manifest
        val phase = _state.value.phase
        if (manifest == null || manifest.identity != requested.identity) return false
        if (clock() - requested.requestedAt !in 0 until HANDOFF_REQUEST_TTL_MS) return false
        if (phase != AndroidUpdatePhase.ReadyToInstall && phase != AndroidUpdatePhase.UpdateAvailable) return false
        update { it.copy(updatePromptVisible = false) }
        val cached = cachedFileFor(manifest.identity)
        if (cached != null) {
            verifyCachedAndHandOff(cached, manifest)
        } else {
            // Android may purge the cache while the process is gone; tell the user instead of dropping the request.
            store.clearVerified()
            update { it.copy(phase = AndroidUpdatePhase.UpdateAvailable) }
            recordResult("更新包已被清理，请重新更新")
        }
        return true
    }

    private fun openInstallAuthorization() {
        try {
            authorizationLauncher.open()
        } catch (error: Exception) {
            MobileDiagnostics.warn("Update", "install_authorization_unavailable category=${error.safeCategory()}")
            update { it.copy(phase = AndroidUpdatePhase.ReadyToInstall) }
            recordResult("无法打开安装授权设置，请稍后重试")
        }
    }

    private fun refreshInstallationHandoff() {
        if (_state.value.phase != AndroidUpdatePhase.AwaitingInstaller) return
        val manifest = _state.value.manifest ?: return
        val installed = inspector.installedVersion()
        if (installed.versionCode >= manifest.app.versionCode) {
            clearPersistedAvailableUpdate()
            update {
                it.copy(
                    phase = AndroidUpdatePhase.UpToDate,
                    installed = installed,
                    manifest = null,
                )
            }
            recordResult("更新安装完成")
        } else {
            update { it.copy(phase = AndroidUpdatePhase.ReadyToInstall, installed = installed) }
            recordResult("安装未完成，可以稍后重试")
        }
    }

    private fun startCheck(origin: UpdateCheckOrigin, now: Long) {
        if (operation?.isActive == true) return
        val phaseOnFailure = _state.value.phase.takeIf {
            _state.value.manifest != null &&
                (it == AndroidUpdatePhase.UpdateAvailable || it == AndroidUpdatePhase.ReadyToInstall)
        } ?: AndroidUpdatePhase.Idle
        activeCheckOrigin = origin
        update {
            it.copy(
                phase = if (origin == UpdateCheckOrigin.Automatic) {
                    AndroidUpdatePhase.CheckingAutomatic
                } else {
                    AndroidUpdatePhase.CheckingManual
                },
                updatePromptVisible = false,
            )
        }
        operation = scope.launch {
            try {
                if (origin == UpdateCheckOrigin.Automatic) store.lastAutomaticCheckAttemptAt = now
                val manifest = repository.check()
                val finalOrigin = activeCheckOrigin ?: origin
                invalidateDifferentCache(manifest.identity)
                when (selectManifest(manifest, _state.value.installed, deviceApi)) {
                    ManifestCheckResult.UpToDate -> {
                        clearPersistedAvailableUpdate()
                        update { it.copy(phase = AndroidUpdatePhase.UpToDate, manifest = null) }
                        recordResult("当前已是最新版本 ${_state.value.installed.versionName}", finalOrigin == UpdateCheckOrigin.Manual)
                    }
                    is ManifestCheckResult.Incompatible -> {
                        clearPersistedAvailableUpdate()
                        update { it.copy(phase = AndroidUpdatePhase.Incompatible, manifest = null) }
                        recordResult("当前设备不支持此版本", finalOrigin == UpdateCheckOrigin.Manual)
                    }
                    is ManifestCheckResult.Available -> acceptAvailable(manifest, finalOrigin)
                }
            } catch (error: Exception) {
                val finalOrigin = activeCheckOrigin ?: origin
                MobileDiagnostics.warn("Update", "check_failed category=${error.safeCategory()}")
                // The retained update was not confirmed in this attempt window, so a failed (silent) automatic check
                // must not open the dialog for it. The user can still reopen it with "检查更新".
                if (phaseOnFailure != AndroidUpdatePhase.Idle) markPromptHandled()
                update { it.copy(phase = phaseOnFailure, updatePromptVisible = false) }
                recordResult("检查更新失败，请重试", finalOrigin == UpdateCheckOrigin.Manual)
            } finally {
                activeCheckOrigin = null
                operation = null
            }
            resumeRequestedHandoff()
        }
    }

    private fun acceptAvailable(manifest: AndroidUpdateManifest, origin: UpdateCheckOrigin) {
        store.lastKnownManifestJson = manifest.sourceJson
        val verified = store.loadVerified()
        val verifiedIsReady = verified?.first == manifest.identity && cachedFile(verified.second)?.isFile == true
        recordResult(if (verifiedIsReady) "安装包已就绪" else "发现新版本 ${manifest.app.versionName}", notify = false)
        update {
            it.copy(
                phase = if (verifiedIsReady) AndroidUpdatePhase.ReadyToInstall else AndroidUpdatePhase.UpdateAvailable,
                manifest = manifest,
                updatePromptVisible = origin == UpdateCheckOrigin.Manual,
            )
        }
        if (origin == UpdateCheckOrigin.Automatic) maybeShowUpdatePrompt()
    }

    private fun showAvailablePrompt() {
        if (_state.value.manifest == null) {
            startCheck(UpdateCheckOrigin.Manual, clock())
            return
        }
        update { it.copy(updatePromptVisible = true) }
    }

    private fun maybeShowUpdatePrompt() {
        val current = _state.value
        val manifest = current.manifest ?: return
        val attemptWindow = store.lastAutomaticCheckAttemptAt ?: return
        if (current.phase != AndroidUpdatePhase.UpdateAvailable &&
            current.phase != AndroidUpdatePhase.ReadyToInstall
        ) return
        if (!foreground || !promptAllowed) return
        if (store.lastPromptedVersionCode == manifest.app.versionCode &&
            store.lastPromptedAttemptWindow == attemptWindow
        ) return
        update { it.copy(updatePromptVisible = true) }
    }

    private fun markPromptHandled() {
        val manifest = _state.value.manifest ?: return
        val attemptWindow = store.lastAutomaticCheckAttemptAt ?: return
        store.lastPromptedVersionCode = manifest.app.versionCode
        store.lastPromptedAttemptWindow = attemptWindow
    }

    private fun restorePersistedState() {
        val installed = inspector.installedVersion()
        val verified = store.loadVerified()
        if (verified != null && installed.versionCode >= verified.first.versionCode) {
            cachedFile(verified.second)?.delete()
            store.clearVerified()
            store.clearHandoffRequest()
            store.lastKnownManifestJson = null
            recordResult("当前已安装版本 ${installed.versionName}", notify = false)
            return
        }
        val manifest = store.lastKnownManifestJson?.let { raw ->
            runCatching { parser.parse(raw.toByteArray()) }.getOrNull()
        }
        if (manifest == null || selectManifest(manifest, installed, deviceApi) !is ManifestCheckResult.Available) {
            verified?.let { cachedFile(it.second)?.delete() }
            store.clearVerified()
            store.clearHandoffRequest()
            store.lastKnownManifestJson = null
            return
        }
        update { it.copy(installed = installed, manifest = manifest, phase = AndroidUpdatePhase.UpdateAvailable) }
        if (verified?.first == manifest.identity) revalidateCached(restoring = true) else store.clearHandoffRequest()
    }

    private fun revalidateCached(restoring: Boolean) {
        val manifest = _state.value.manifest ?: return
        if (operation?.isActive == true) return
        val file = cachedFileFor(manifest.identity)
        if (file == null) {
            store.clearVerified()
            update { it.copy(phase = AndroidUpdatePhase.UpdateAvailable) }
            return
        }
        restoringVerifiedPackage = restoring
        operation = scope.launch {
            update { it.copy(phase = AndroidUpdatePhase.Verifying) }
            try {
                when (val result = withContext(ioDispatcher) { inspector.verify(file, manifest) }) {
                    ApkVerificationResult.Valid -> update { it.copy(phase = AndroidUpdatePhase.ReadyToInstall) }
                    is ApkVerificationResult.Invalid -> verificationFailed(file, result.category)
                }
            } catch (error: Exception) {
                verificationFailed(file, error.safeCategory())
            } finally {
                if (restoring) {
                    restoringVerifiedPackage = false
                    operation = null
                    val manualPending = pendingManualPrompt
                    val automaticPending = pendingAutomaticCheck
                    pendingManualPrompt = false
                    pendingAutomaticCheck = false
                    when {
                        // A deferred "立即更新" request outranks a check made while the cache was re-validated.
                        resumeRequestedHandoff() -> Unit
                        // No "正在检查更新" toast here: it would replace a verification-failure toast before it shows.
                        manualPending && _state.value.phase == AndroidUpdatePhase.ReadyToInstall -> showAvailablePrompt()
                        manualPending -> startCheck(UpdateCheckOrigin.Manual, clock())
                        automaticPending -> startAutomaticCheck()
                    }
                }
            }
        }
    }

    private fun verificationFailed(file: File?, category: String) {
        repository.deleteCached(file)
        store.clearVerified()
        store.clearHandoffRequest()
        MobileDiagnostics.warn("Update", "verification_failed category=$category")
        update { it.copy(phase = AndroidUpdatePhase.UpdateAvailable) }
        recordResult("更新包验证失败，请重新更新")
    }

    private fun invalidateDifferentCache(identity: UpdatePackageIdentity) {
        val saved = store.loadVerified() ?: return
        if (saved.first != identity) {
            cachedFile(saved.second)?.delete()
            store.clearVerified()
            store.clearHandoffRequest()
        }
    }

    private fun clearPersistedAvailableUpdate() {
        store.lastKnownManifestJson = null
        store.loadVerified()?.let { cachedFile(it.second)?.delete() }
        store.clearVerified()
        store.clearHandoffRequest()
    }

    private fun cachedFileFor(identity: UpdatePackageIdentity): File? {
        val saved = store.loadVerified() ?: return null
        if (saved.first != identity) return null
        return cachedFile(saved.second)?.takeIf(File::isFile)
    }

    private fun cachedFile(relativePath: String): File? {
        val file = File(cacheRoot, relativePath)
        return file.takeIf { it.canonicalPath.startsWith(cacheRoot.canonicalPath + File.separator) }
    }

    private fun showToast(message: String) {
        val toast = UpdateToastMessage(nextToastId++, message)
        update { it.copy(toastMessage = toast) }
    }

    private fun recordResult(message: String, notify: Boolean = true) {
        store.saveResult(_state.value.installed.versionCode, message)
        update { it.copy(lastResult = message) }
        if (notify) showToast(message)
    }

    private inline fun update(block: (AndroidUpdateUiState) -> AndroidUpdateUiState) {
        _state.value = block(_state.value)
    }

    companion object {
        internal const val AUTOMATIC_INTERVAL_MS = 24L * 60L * 60L * 1000L
        internal const val HANDOFF_REQUEST_TTL_MS = AUTOMATIC_INTERVAL_MS
    }
}

internal fun automaticCheckDue(now: Long, lastAttempt: Long?): Boolean =
    lastAttempt == null || now - lastAttempt !in 0 until AndroidUpdateController.AUTOMATIC_INTERVAL_MS

private fun Exception.safeCategory(): String =
    (message ?: javaClass.simpleName).substringBefore(':').take(48).replace(Regex("[^A-Za-z0-9_-]"), "_")
