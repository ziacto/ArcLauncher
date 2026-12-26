package dev.arc.launcher.data.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Supplies the AES key that wraps stored secrets. Production uses the hardware-backed Android Keystore. */
fun interface KeyProvider {
    fun key(): SecretKey
}

/**
 * AES-256-GCM key that never leaves the Android Keystore (TEE/StrongBox where the phone has one).
 *
 * Deliberately NOT setUnlockedDeviceRequired(true): (1) Keystore properties are fixed when a key is generated, so
 * it would need a new alias, and every secret already stored under [ALIAS] would have to be migrated (decrypt with
 * the old key, re-encrypt with the new) or be lost; (2) more importantly, such a key can't be used while the phone
 * is locked, and hands-free Andy (wake word with the screen off/locked, voice restarted after a reboot) needs the
 * provider key exactly then. Revisit only together with a migration and a locked-phone fallback.
 */
object AndroidKeystoreKeyProvider : KeyProvider {
    private const val ALIAS = "arc_ai_secrets_v1"

    override fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }
}

/**
 * API keys, one per provider, encrypted with AES/GCM (random 12-byte IV prepended) and stored in their
 * own prefs file, which the backup rules exclude so keys never leave the phone. Plaintext is never
 * logged and is only handed to the HTTP client; the UI gets [masked] instead.
 */
class SecureStore(context: Context, private val keys: KeyProvider = AndroidKeystoreKeyProvider) {
    private val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun put(provider: ProviderKind, secret: String) = putSlot(provider.name, secret)

    fun get(provider: ProviderKind): String? = getSlot(provider.name)

    fun has(provider: ProviderKind) = sp.contains(provider.name)

    fun clear(provider: ProviderKind) = sp.edit { remove(provider.name) }

    /**
     * A secret that belongs to no AI provider (e.g. the cloud voice's own key), in the same encrypted file.
     * Names live in their own namespace, so they can never collide with a provider's slot.
     */
    fun putNamed(name: String, secret: String) = putSlot(NAMED + name, secret)

    fun getNamed(name: String): String? = getSlot(NAMED + name)

    fun hasNamed(name: String) = sp.contains(NAMED + name)

    fun clearNamed(name: String) = sp.edit { remove(NAMED + name) }

    private fun putSlot(slot: String, secret: String) {
        val s = secret.trim()
        if (s.isEmpty()) return sp.edit { remove(slot) }
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, keys.key()) }
        val blob = cipher.iv + cipher.doFinal(s.toByteArray(Charsets.UTF_8))
        sp.edit { putString(slot, Base64.encodeToString(blob, Base64.NO_WRAP)) }
    }

    private fun getSlot(slot: String): String? {
        val b64 = sp.getString(slot, null) ?: return null
        return runCatching {
            val blob = Base64.decode(b64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, keys.key(), GCMParameterSpec(128, blob, 0, IV_BYTES))
            String(cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES), Charsets.UTF_8)
        }.getOrNull() // a reset Keystore (e.g. after a device restore) just means "no key saved"
    }

    /** "sk-…abcd": enough to recognise a key, never enough to use it. */
    fun masked(provider: ProviderKind): String? = get(provider)?.let(::mask)

    companion object {
        const val FILE = "arc_ai_secure"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val NAMED = "named:"

        fun mask(secret: String): String =
            if (secret.length <= 8) "••••" else "${secret.take(3)}…${secret.takeLast(4)}"
    }
}
