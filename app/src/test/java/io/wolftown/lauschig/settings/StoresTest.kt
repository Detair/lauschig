package io.wolftown.lauschig.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StoresTest {
    @Test fun aDamagedFile_startsEmpty_andCanBeWrittenAgain() = runBlocking {
        val file = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "damaged.preferences_pb")
        file.writeBytes(ByteArray(64) { 0xFF.toByte() })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(corruptionHandler = emptyWhenDamaged("test"), scope = scope) { file }
            val key = stringPreferencesKey("k")
            assertNull(store.data.first()[key])
            store.edit { it[key] = "v" }
            assertEquals("v", store.data.first()[key])
        } finally {
            scope.cancel()
        }
    }
}
