package com.mycodex.mobile.updates

import android.content.Context

internal interface UpdateStateStore {
    var lastAutomaticCheckAttemptAt: Long?
    var lastPromptedVersionCode: Long?
    var lastPromptedAttemptWindow: Long?
    var lastKnownManifestJson: String?
    fun lastResult(versionCode: Long): String?
    fun saveResult(versionCode: Long, message: String?)
    fun saveVerified(identity: UpdatePackageIdentity, relativePath: String)
    fun loadVerified(): Pair<UpdatePackageIdentity, String>?
    fun clearVerified()

    /** The package whose explicit "立即更新" request still has to open the installer once the app is in the foreground. */
    fun saveHandoffRequest(request: UpdateHandoffRequest)
    fun loadHandoffRequest(): UpdateHandoffRequest?
    fun clearHandoffRequest()
}

internal class AndroidUpdateStore(context: Context) : UpdateStateStore {
    private val preferences = context.getSharedPreferences("android_updates", Context.MODE_PRIVATE)

    override var lastAutomaticCheckAttemptAt: Long?
        get() = preferences.getLong(KEY_LAST_ATTEMPT, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
        set(value) = editLong(KEY_LAST_ATTEMPT, value)

    override var lastPromptedVersionCode: Long?
        get() = preferences.getLong(KEY_LAST_PROMPT_VERSION, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
        set(value) = editLong(KEY_LAST_PROMPT_VERSION, value)

    override var lastPromptedAttemptWindow: Long?
        get() = preferences.getLong(KEY_LAST_PROMPT_WINDOW, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
        set(value) = editLong(KEY_LAST_PROMPT_WINDOW, value)

    override var lastKnownManifestJson: String?
        get() = preferences.getString(KEY_MANIFEST, null)
        set(value) = preferences.edit().apply { if (value == null) remove(KEY_MANIFEST) else putString(KEY_MANIFEST, value) }.apply()

    override fun lastResult(versionCode: Long): String? =
        preferences.getString("lastResult", null).takeIf { preferences.getLong("lastResultVersion", -1L) == versionCode }

    override fun saveResult(versionCode: Long, message: String?) {
        preferences.edit().putLong("lastResultVersion", versionCode).putString("lastResult", message).apply()
    }

    override fun saveVerified(identity: UpdatePackageIdentity, relativePath: String) {
        preferences.edit()
            .putLong(KEY_VERIFIED_VERSION, identity.versionCode)
            .putString(KEY_VERIFIED_NAME, identity.fileName)
            .putLong(KEY_VERIFIED_SIZE, identity.size)
            .putString(KEY_VERIFIED_SHA, identity.sha256)
            .putString(KEY_VERIFIED_PATH, relativePath)
            .apply()
    }

    override fun loadVerified(): Pair<UpdatePackageIdentity, String>? {
        val identity = loadIdentity(KEY_VERIFIED_VERSION, KEY_VERIFIED_NAME, KEY_VERIFIED_SIZE, KEY_VERIFIED_SHA) ?: return null
        val path = preferences.getString(KEY_VERIFIED_PATH, null)
        if (path.isNullOrBlank()) return null
        return identity to path
    }

    override fun clearVerified() {
        preferences.edit()
            .remove(KEY_VERIFIED_VERSION)
            .remove(KEY_VERIFIED_NAME)
            .remove(KEY_VERIFIED_SIZE)
            .remove(KEY_VERIFIED_SHA)
            .remove(KEY_VERIFIED_PATH)
            .apply()
    }

    override fun saveHandoffRequest(request: UpdateHandoffRequest) {
        preferences.edit()
            .putLong(KEY_HANDOFF_VERSION, request.identity.versionCode)
            .putString(KEY_HANDOFF_NAME, request.identity.fileName)
            .putLong(KEY_HANDOFF_SIZE, request.identity.size)
            .putString(KEY_HANDOFF_SHA, request.identity.sha256)
            .putLong(KEY_HANDOFF_REQUESTED_AT, request.requestedAt)
            .apply()
    }

    override fun loadHandoffRequest(): UpdateHandoffRequest? {
        val identity = loadIdentity(KEY_HANDOFF_VERSION, KEY_HANDOFF_NAME, KEY_HANDOFF_SIZE, KEY_HANDOFF_SHA) ?: return null
        if (!preferences.contains(KEY_HANDOFF_REQUESTED_AT)) return null
        return UpdateHandoffRequest(identity, preferences.getLong(KEY_HANDOFF_REQUESTED_AT, 0L))
    }

    override fun clearHandoffRequest() {
        preferences.edit()
            .remove(KEY_HANDOFF_VERSION)
            .remove(KEY_HANDOFF_NAME)
            .remove(KEY_HANDOFF_SIZE)
            .remove(KEY_HANDOFF_SHA)
            .remove(KEY_HANDOFF_REQUESTED_AT)
            .apply()
    }

    private fun loadIdentity(versionKey: String, nameKey: String, sizeKey: String, shaKey: String): UpdatePackageIdentity? {
        val version = preferences.getLong(versionKey, Long.MIN_VALUE)
        val name = preferences.getString(nameKey, null)
        val size = preferences.getLong(sizeKey, Long.MIN_VALUE)
        val sha = preferences.getString(shaKey, null)
        if (version <= 0 || name.isNullOrBlank() || size <= 0 || sha.isNullOrBlank()) return null
        return UpdatePackageIdentity(version, name, size, sha)
    }

    private fun editLong(key: String, value: Long?) {
        preferences.edit().apply { if (value == null) remove(key) else putLong(key, value) }.apply()
    }

    companion object {
        private const val KEY_LAST_ATTEMPT = "lastAutomaticCheckAttemptAt"
        private const val KEY_LAST_PROMPT_VERSION = "lastPromptedVersionCode"
        private const val KEY_LAST_PROMPT_WINDOW = "lastPromptedAttemptWindow"
        private const val KEY_MANIFEST = "lastKnownAvailableManifest"
        private const val KEY_VERIFIED_VERSION = "verifiedVersionCode"
        private const val KEY_VERIFIED_NAME = "verifiedFileName"
        private const val KEY_VERIFIED_SIZE = "verifiedSize"
        private const val KEY_VERIFIED_SHA = "verifiedSha256"
        private const val KEY_VERIFIED_PATH = "verifiedPackageRelativePath"
        private const val KEY_HANDOFF_VERSION = "handoffRequestVersionCode"
        private const val KEY_HANDOFF_NAME = "handoffRequestFileName"
        private const val KEY_HANDOFF_SIZE = "handoffRequestSize"
        private const val KEY_HANDOFF_SHA = "handoffRequestSha256"
        private const val KEY_HANDOFF_REQUESTED_AT = "handoffRequestedAt"
    }
}
