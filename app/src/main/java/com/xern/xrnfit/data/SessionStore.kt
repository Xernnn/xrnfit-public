package com.xern.xrnfit.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val RENEW_AFTER_MS = 7 * 86_400_000L // sessions last 30 days

/** A sign-in: the session cookie a password was traded for, or a device login ([token]), which has no cookie and isn't renewed. */
data class Session(val address: String, val user: String, val cookie: String, val madeAt: Long, val token: String? = null) {
    fun isOld(nowMs: Long): Boolean = token == null && nowMs - madeAt >= RENEW_AFTER_MS
}

/** Where this phone keeps its sign-in, sealed. The password itself is never stored. */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    val lastAddress: String? get() = prefs.getString(ADDRESS, null)
    val lastUser: String? get() = prefs.getString(USER, null)

    /** Whether a sign-in is kept, without opening it. */
    val signedIn: Boolean get() = prefs.contains(COOKIE) || prefs.contains(TOKEN)

    fun load(): Session? {
        val address = lastAddress ?: return null
        val user = lastUser ?: return null
        prefs.getString(TOKEN, null)?.let { sealed ->
            val token = runCatching { Sealed.open(sealed) }.getOrNull() ?: return null
            return Session(address, user, "", prefs.getLong(MADE_AT, 0), token)
        }
        val sealed = prefs.getString(COOKIE, null) ?: return null
        val cookie = runCatching { Sealed.open(sealed) }.getOrNull() ?: return null
        return Session(address, user, cookie, prefs.getLong(MADE_AT, 0))
    }

    fun save(session: Session) {
        val edit = prefs.edit()
            .putString(ADDRESS, session.address)
            .putString(USER, session.user)
            .putLong(MADE_AT, session.madeAt)
        if (session.token != null) edit.putString(TOKEN, Sealed.seal(session.token)).remove(COOKIE) else edit.putString(COOKIE, Sealed.seal(session.cookie)).remove(TOKEN)
        edit.apply()
    }

    /** Forgets the session or the device login, keeping the address and name, so signing back in is only the password or the login. */
    fun forgetCookie() {
        prefs.edit().remove(COOKIE).remove(TOKEN).remove(MADE_AT).apply()
    }

    private companion object {
        const val ADDRESS = "address"
        const val USER = "user"
        const val COOKIE = "cookie"
        const val TOKEN = "deviceLogin"
        const val MADE_AT = "madeAt"
    }
}

/** Encrypts with a key that stays inside the phone's keystore, so the file alone is no use. */
internal object Sealed {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "xrnfit-session"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    fun seal(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()))
    }

    fun open(sealed: String): String {
        val bytes = Base64.getDecoder().decode(sealed)
        val spec = GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES)
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key(), spec) }
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    }
}
