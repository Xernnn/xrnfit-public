/*
 * Proving to the watch that this phone holds its auth key, after Gadgetbridge's XiaomiAuthService
 * (AGPL-3.0, commit 3c30da0). Pure: the link carries the bytes.
 *
 * 1. Phone → watch: 1/26 with a fresh 16-byte nonce.
 * 2. Watch → phone: 1/26 with its nonce and HMAC-SHA256(decrypt key, watch nonce ‖ phone nonce);
 *    the session keys come from the auth key and both nonces. A wrong HMAC means a wrong auth key.
 * 3. Phone → watch: 1/27 with HMAC-SHA256(encrypt key, phone nonce ‖ watch nonce) and the phone's
 *    description, AES-CCM under the encrypt key and nonce ‖ 8 zero bytes.
 * 4. Watch → phone: 1/27. Gadgetbridge takes any answer as success; so does this.
 */
package com.xern.xrnfit.watch.link

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import java.security.SecureRandom

class AuthFailed(message: String) : Exception(message)

class Handshake(
    private val secret: ByteArray,
    private val phoneNonce: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
) {
    fun start(): ByteArray = Commands.nonce(phoneNonce)

    /** The watch's answer to [start] → the confirmation to send and the session's keys. */
    fun answer(reply: Command, deviceInfo: ByteArray): Pair<ByteArray, SessionKeys> {
        if (reply.type != 1 || reply.subtype != Commands.AUTH_NONCE) throw AuthFailed("expected 1/26, got $reply")
        val verify = reply.auth?.msg(31) ?: throw AuthFailed("the watch sent no nonce (status ${reply.status})")
        val watchNonce = verify.bytes(1) ?: throw AuthFailed("the watch sent no nonce")
        val theirs = verify.bytes(2) ?: throw AuthFailed("the watch sent no HMAC")
        val keys = WatchCrypto.keys(secret, phoneNonce, watchNonce)
        val expected = WatchCrypto.hmac(keys.decrypt, watchNonce, phoneNonce)
        if (!java.security.MessageDigest.isEqual(expected, theirs)) throw AuthFailed("the watch doesn't know this auth key")
        val proof = WatchCrypto.hmac(keys.encrypt, phoneNonce, watchNonce)
        val info = WatchCrypto.ccmEncrypt(keys.encrypt, keys.encryptNonce + ByteArray(8), deviceInfo)
        return Commands.confirm(proof, info) to keys
    }
}
