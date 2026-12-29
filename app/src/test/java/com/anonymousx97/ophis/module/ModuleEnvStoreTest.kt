package com.anonymousx97.ophis.module

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anonymousx97.ophis.manager.KeyCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModuleEnvStoreTest {

    private class FakeCipher(override val available: Boolean = true) : KeyCipher {
        override fun encrypt(plainText: String): String = "enc:$plainText"
        override fun decrypt(encrypted: String): String? =
            if (encrypted.startsWith("enc:")) encrypted.removePrefix("enc:") else null
    }

    private fun newStore(cipher: KeyCipher = FakeCipher()): ModuleEnvStore {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ctx.getSharedPreferences("test_module_env_${System.nanoTime()}", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        return ModuleEnvStore(prefs, cipher)
    }

    @Test
    fun roundTripsAndIsolatesModules() {
        val store = newStore()
        assertTrue(store.set("alpha", "API_KEY", "secret-a"))
        assertTrue(store.set("beta", "API_KEY", "secret-b"))

        assertEquals("secret-a", store.get("alpha", "API_KEY"))
        assertEquals("secret-b", store.get("beta", "API_KEY"))
        assertNull(store.get("alpha", "MISSING"))
        assertEquals(listOf("API_KEY"), store.listKeys("alpha"))
        assertTrue(store.delete("alpha", "API_KEY"))
        assertNull(store.get("alpha", "API_KEY"))
        assertEquals("secret-b", store.get("beta", "API_KEY"))
    }

    @Test
    fun rejectsInvalidKeysAndOverlongValues() {
        val store = newStore()
        assertFalse(store.set("alpha", "1BAD", "v"))
        assertFalse(store.set("alpha", "BAD KEY", "v"))
        assertFalse(store.set("alpha", "GOOD", "x".repeat(ModuleEnvStore.MAX_VALUE_CHARS + 1)))
        assertFalse(store.set("../evil", "API_KEY", "v"))
    }

    @Test
    fun failsClosedWhenCipherUnavailable() {
        val store = newStore(FakeCipher(available = false))
        assertFalse(store.set("alpha", "API_KEY", "secret"))
        assertNull(store.get("alpha", "API_KEY"))
    }
}
