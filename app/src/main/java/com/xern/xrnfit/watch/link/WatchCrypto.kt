/*
 * The watch's cryptography, from Gadgetbridge's XiaomiAuthService (AGPL-3.0, commit 3c30da0):
 * - the session keys: HKDF-SHA256 (RFC 5869) of the owner's 16-byte auth key, salted with both
 *   nonces, info "miwear-auth", 64 bytes;
 * - AES-CCM with a 12-byte nonce and a 4-byte tag, for the auth step's device info. Android's
 *   crypto has no CCM, so it's written here on AES/ECB, per NIST SP 800-38C;
 * - V2 traffic: AES-CTR whose IV is the key itself, restarted for every message. That's what the
 *   watch does ("I wish I was kidding", Gadgetbridge notes).
 */
package com.xern.xrnfit.watch.link

import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class SessionKeys(val decrypt: ByteArray, val encrypt: ByteArray, val decryptNonce: ByteArray, val encryptNonce: ByteArray)

object WatchCrypto {
    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = hmac(prk, t, info, byteArrayOf(i.toByte()))
            out.write(t)
            i++
        }
        return out.toByteArray().copyOf(length)
    }

    fun keys(secret: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray): SessionKeys {
        val k = hkdf(phoneNonce + watchNonce, secret, "miwear-auth".toByteArray(), 64)
        return SessionKeys(k.copyOfRange(0, 16), k.copyOfRange(16, 32), k.copyOfRange(32, 36), k.copyOfRange(36, 40))
    }

    /** The owner's key as Mi Fitness logged it: 32 hex digits, "0x" allowed. */
    fun parseKey(hex: String): ByteArray? {
        val h = hex.trim().removePrefix("0x").removePrefix("0X")
        if (h.length != 32 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return ByteArray(16) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun ecb(key: ByteArray): Cipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }

    private const val TAG = 4

    /** CCM's counter block i: flags L-1 = 2, the nonce, i as 3 bytes big-endian. */
    private fun counter(nonce: ByteArray, i: Int) = byteArrayOf(2) + nonce + byteArrayOf((i ushr 16).toByte(), (i ushr 8).toByte(), i.toByte())

    private fun cbcMac(aes: Cipher, nonce: ByteArray, plain: ByteArray): ByteArray {
        // B0: flags = (tag length - 2) / 2 << 3 | (L - 1), no associated data; then the length, 3 bytes.
        val b0 = byteArrayOf((((TAG - 2) / 2) shl 3 or 2).toByte()) + nonce +
            byteArrayOf((plain.size ushr 16).toByte(), (plain.size ushr 8).toByte(), plain.size.toByte())
        var x = aes.doFinal(b0)
        var i = 0
        while (i < plain.size) {
            val block = ByteArray(16)
            plain.copyInto(block, 0, i, minOf(i + 16, plain.size))
            for (k in 0 until 16) block[k] = (block[k].toInt() xor x[k].toInt()).toByte()
            x = aes.doFinal(block)
            i += 16
        }
        return x.copyOf(TAG)
    }

    private fun ctrXor(aes: Cipher, nonce: ByteArray, data: ByteArray): ByteArray {
        val out = data.copyOf()
        var i = 0
        var block = 1
        while (i < out.size) {
            val s = aes.doFinal(counter(nonce, block++))
            for (k in 0 until minOf(16, out.size - i)) out[i + k] = (out[i + k].toInt() xor s[k].toInt()).toByte()
            i += 16
        }
        return out
    }

    /** AES-CCM: the ciphertext followed by a 4-byte tag. [nonce] is 12 bytes. */
    fun ccmEncrypt(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray {
        require(nonce.size == 12)
        val aes = ecb(key)
        val tag = cbcMac(aes, nonce, plain)
        val s0 = aes.doFinal(counter(nonce, 0))
        for (k in 0 until TAG) tag[k] = (tag[k].toInt() xor s0[k].toInt()).toByte()
        return ctrXor(aes, nonce, plain) + tag
    }

    /** The plaintext, or null when the tag doesn't match. */
    fun ccmDecrypt(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray? {
        require(nonce.size == 12)
        if (data.size < TAG) return null
        val aes = ecb(key)
        val plain = ctrXor(aes, nonce, data.copyOf(data.size - TAG))
        val tag = cbcMac(aes, nonce, plain)
        val s0 = aes.doFinal(counter(nonce, 0))
        var diff = 0
        for (k in 0 until TAG) diff = diff or ((tag[k].toInt() xor s0[k].toInt()) xor data[data.size - TAG + k].toInt())
        return if (diff and 0xFF == 0) plain else null
    }

    /** V2 traffic, both directions: AES-CTR with the key as its own IV. */
    fun ctr(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key)) }.doFinal(data)
}
