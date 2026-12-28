package com.mycodex.mobile.cloud

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.*
import org.junit.Test

class CloudSessionRecoveryTest {
    @Test fun unreadableSessionCanRecoverWithoutDroppingTheDeviceIdentity() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val directory = createTempDirectory(app.cacheDir.toPath(), "session-recovery").toFile()
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = directory
        }
        try {
            CloudSessionStore(context).save(CloudSession("account", "phone", "test-token"))
            val file = File(directory, "mycodex-cloud-session")
            val valid = file.readBytes()
            file.writeBytes(byteArrayOf(1, 2, 3))
            val store = CloudSessionStore(context)
            assertTrue(store.storageUnavailable.value)
            assertFalse(store.owns("account", "phone"))
            store.reloadIdentity()
            assertTrue(store.storageUnavailable.value)
            file.writeBytes(valid)
            store.reloadIdentity()
            assertFalse(store.storageUnavailable.value)
            assertTrue(store.owns("account", "phone"))
            store.clearIfCurrent("other-token")
            assertEquals("account", store.accountId.value)
            store.save(CloudSession("account", "other-phone", "new-token"))
            assertEquals("other-phone", store.identity.value?.deviceId)
            assertFalse(store.owns("account", "phone"))
            store.clearIfCurrent("new-token")
            assertNull(store.accountId.value)
        } finally {
            directory.deleteRecursively()
        }
    }
}
