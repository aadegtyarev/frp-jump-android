package ru.adsrv.frpjump.wbcloud

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import ru.adsrv.frpjump.store.AtomicTextFile
import ru.adsrv.frpjump.store.KeystoreSecretBox
import java.io.File
import java.util.UUID

/** Synthetic tokens, a private disposable file, and a real Android Keystore key. */
@RunWith(AndroidJUnit4::class)
class WbCloudKeystoreTest {
    @Test fun tokensAreSealedReloadedAndForgotten() = runBlocking {
        val id = UUID.randomUUID().toString()
        val alias = "frpjump-wb-session-test-$id"
        val file = File(ApplicationProvider.getApplicationContext<Context>().filesDir, "wb-session-test-$id.json")
        val storage = AtomicTextFile(file)
        val box = KeystoreSecretBox(alias)
        val api = WbCloudApi()
        val access = "synthetic-access-canary-$id"
        val refresh = "synthetic-refresh-canary-$id"
        try {
            WbSession(storage, box, api).saveInitial(WbIdentity("test-user", "test@example.invalid"), WbTokens(access, refresh))
            val onDisk = file.readText()
            assertFalse(onDisk.contains(access))
            assertFalse(onDisk.contains(refresh))

            val reloaded = WbSession(AtomicTextFile(file), KeystoreSecretBox(alias), api)
            assertEquals(access, reloaded.request { it })

            box.destroy()
            val afterKeyLoss = WbSession(AtomicTextFile(file), KeystoreSecretBox(alias), api)
            try {
                afterKeyLoss.request { it }
                fail("A session whose key was destroyed must require sign-in")
            } catch (_: WbReauthenticationRequired) { }

            afterKeyLoss.prepareForget(keepIdentity = false)
            assertFalse(file.exists())
            try {
                WbSession(AtomicTextFile(file), KeystoreSecretBox(alias), api).request { it }
                fail("A forgotten session must require sign-in")
            } catch (_: WbReauthenticationRequired) { }
        } finally {
            storage.delete()
            box.destroy()
        }
    }
}
