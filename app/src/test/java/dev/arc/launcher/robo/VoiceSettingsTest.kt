package dev.arc.launcher.robo

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.arc.launcher.data.ai.KeyProvider
import dev.arc.launcher.data.ai.ProviderKind
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.data.voice.CloudVoice
import dev.arc.launcher.data.voice.VoiceSettings
import dev.arc.launcher.data.voice.VoiceSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import javax.crypto.KeyGenerator

/** Voice source, cloud setup and language survive a restart; the cloud key has its own encrypted slot. */
@RunWith(AndroidJUnit4::class)
class VoiceSettingsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun adbTestCommandsAreOffUntilSwitchedOn() {
        // Persistence, on a fresh instance over this test's prefs.
        val fresh = VoiceSettings.reload(ctx)
        assertFalse("off on a new install", fresh.allowAdbTestCommands)
        fresh.allowAdbTestCommands = true
        assertTrue(VoiceSettings.reload(ctx).allowAdbTestCommands)
        fresh.allowAdbTestCommands = false
        assertEquals("allow_adb_test_commands", VoiceSettings.ADB_TEST_COMMANDS_KEY)
        // The receiver's gate reads the process-wide instance (the one the static setter writes).
        val live = VoiceSettings.get(ctx)
        live.allowAdbTestCommands = false
        val debuggable = (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        assertEquals("a release build ignores adb sentences by default", debuggable, dev.arc.launcher.data.voice.VoiceTestReceiver.accepts(ctx))
        VoiceSettings.setAllowAdbTestCommands(ctx, true)
        assertTrue(live.allowAdbTestCommands)
        assertTrue(dev.arc.launcher.data.voice.VoiceTestReceiver.accepts(ctx))
        live.allowAdbTestCommands = false
    }

    @Test fun defaultsAndPersistence() {
        val s = VoiceSettings.reload(ctx)
        assertEquals("new installs speak with the phone (free)", VoiceSource.PHONE, s.source.value)
        assertEquals(CloudVoice.OPENCODE_ZEN, s.cloudBaseUrl.value)
        assertEquals("kokoro-82m", s.cloudModel.value)
        assertEquals("am_michael", s.cloudVoice.value)
        assertTrue(s.cloudUseAiKey.value)
        assertNull(s.locale.value)

        s.setSource(VoiceSource.CLOUD)
        s.setCloudVoice("bf_emma")
        s.setCloudUseAiKey(false)
        s.setCloudBaseUrl("  https://example.com/v1 ")
        s.setCloudModel("")
        s.setSystemVoiceName("en-us-x-iol-network")
        s.setLocale("es-MX")

        val again = VoiceSettings.reload(ctx)
        assertEquals(VoiceSource.CLOUD, again.source.value)
        assertEquals("bf_emma", again.cloudVoice.value)
        assertFalse(again.cloudUseAiKey.value)
        assertEquals("https://example.com/v1", again.cloudBaseUrl.value)
        assertEquals("a blank model goes back to the default", "kokoro-82m", again.cloudModel.value)
        assertEquals("es-MX", again.locale.value)
        assertEquals("es", again.effectiveLocale().language)
        assertEquals("MX", again.effectiveLocale().country)
        assertNull("a new language forgets the old language's voice", again.systemVoiceName.value)

        again.setLocale(null)
        assertNull(VoiceSettings.reload(ctx).locale.value)
    }

    @Test fun namedSecretIsEncryptedAndSeparateFromProviders() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecureStore(ctx, KeyProvider { key })
        store.put(ProviderKind.OPENCODE_GO, "sk-provider-key-1234")
        store.putNamed(VoiceSettings.CLOUD_KEY_SLOT, "sk-voice-key-abcd")
        assertEquals("sk-voice-key-abcd", store.getNamed(VoiceSettings.CLOUD_KEY_SLOT))
        assertEquals("sk-provider-key-1234", store.get(ProviderKind.OPENCODE_GO))
        val raw = ctx.getSharedPreferences(SecureStore.FILE, 0).all.values.joinToString()
        assertFalse(raw.contains("voice-key"))
        store.clearNamed(VoiceSettings.CLOUD_KEY_SLOT)
        assertFalse(store.hasNamed(VoiceSettings.CLOUD_KEY_SLOT))
        assertEquals("sk-provider-key-1234", store.get(ProviderKind.OPENCODE_GO))
    }
}
