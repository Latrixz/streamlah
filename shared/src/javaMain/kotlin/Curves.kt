package com.streamlah

import org.bouncycastle.math.ec.rfc7748.X25519
import org.bouncycastle.math.ec.rfc8032.Ed25519

/** Bouncy Castle's (MIT, already here for shared folders): a hundred times quicker than Curve's own on a TV's processor. */
internal actual val platformCurve: CurveOps? = runCatching { Class.forName("org.bouncycastle.math.ec.rfc8032.Ed25519"); BouncyCurve }.getOrNull()

private object BouncyCurve : CurveOps {
    override fun x25519(scalar: ByteArray, point: ByteArray) = ByteArray(32).also { X25519.scalarMult(scalar, 0, point, 0, it, 0) }
    override fun publicKey(seed: ByteArray) = ByteArray(32).also { Ed25519.generatePublicKey(seed, 0, it, 0) }
    override fun sign(message: ByteArray, seed: ByteArray) = ByteArray(64).also { Ed25519.sign(seed, 0, message, 0, message.size, it, 0) }
    override fun verify(message: ByteArray, sig: ByteArray, publicKey: ByteArray) = runCatching { Ed25519.verify(sig, 0, publicKey, 0, message, 0, message.size) }.getOrDefault(false)
}
