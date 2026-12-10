package vn.tp.yue.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import vn.tp.yue.nativecore.YueNative
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AndroidKeyStore AES-256-GCM cipher for stored web credentials.
 * v2 binds GCM Additional Authenticated Data (AAD) to `host|username` to prevent row tampering.
 * Keys never leave the device keystore; credentials stay sealed until explicitly unlocked.
 */
object YuePasswordVault {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "yue_pwd_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        kg.init(spec)
        return kg.generateKey()
    }

    private fun aadBytes(host: String, username: String): ByteArray =
        "${host.lowercase()}|$username".toByteArray(Charsets.UTF_8)

    fun encryptFor(host: String, username: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aadBytes(host, username))
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(sealed, Base64.NO_WRAP)
        return "v2:$ivB64:$ctB64"
    }

    fun decryptEntry(entry: YuePrefsClient.CredentialEntry): String {
        val token = entry.passwordEnc
        val isV2 = token.startsWith("v2:")
        if (!isV2 && !token.startsWith("v1:")) return ""
        val parts = token.split(':', limit = 3)
        if (parts.size != 3) return ""
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val sealed = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            if (isV2) {
                cipher.updateAAD(aadBytes(entry.host, entry.username))
            }
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun saveLogin(ctx: Context, url: String, username: String, plainPassword: String): Boolean {
        val host = YueNative.nativeExtractHost(url)
        val u = username.trim()
        if (host.isEmpty() || u.isEmpty() || plainPassword.isEmpty()) return false
        val enc = runCatching { encryptFor(host, u, plainPassword) }.getOrDefault("")
        if (enc.isEmpty()) return false
        YuePrefsClient.saveCredential(ctx, host, u, enc)
        return true
    }

    /** Returns matching credential metadata ONLY (passwords stay sealed until user unlocks/picks one). */
    fun listEntriesForUrl(ctx: Context, url: String): List<YuePrefsClient.CredentialEntry> {
        val host = YueNative.nativeExtractHost(url)
        if (host.isEmpty()) return emptyList()
        return YuePrefsClient.loadCredentials(ctx, host)
    }
}
