// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock.adb

import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/**
 * The app's adb identity, like a computer's `~/.android/adbkey`: an RSA-2048 key that's sent to
 * the phone when pairing, and a self-signed certificate for that key that the phone checks on
 * every TLS connection afterwards.
 */
class AdbKey(val privateKey: PrivateKey, val publicKey: RSAPublicKey) {
  val certificate: X509Certificate by lazy { selfSigned() }

  /** The key the way adb writes it in `adbkey.pub`: base64 of Android's RSA struct, then a name. */
  fun adbPublicKey(name: String): String {
    val n = publicKey.modulus
    val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(64) // modulus size in 32-bit words
    val r32 = BigInteger.ONE.shiftLeft(32)
    buf.putInt(r32.subtract(n.mod(r32).modInverse(r32)).toInt()) // -1 / n[0] mod 2^32
    buf.put(le(n, 256))
    buf.put(le(BigInteger.ONE.shiftLeft(4096).mod(n), 256)) // (2^2048)^2 mod n
    buf.putInt(publicKey.publicExponent.toInt())
    return Base64.getEncoder().encodeToString(buf.array()) + " " + name
  }

  /** A TLS context that presents our certificate and, like adb, accepts any server certificate. */
  fun tlsContext(): SSLContext = SSLContext.getInstance("TLSv1.3").apply {
    init(arrayOf(keyManager()), arrayOf(AcceptAny), null)
  }

  private fun keyManager() = object : X509ExtendedKeyManager() {
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
    override fun getCertificateChain(alias: String?) = arrayOf(certificate)
    override fun getPrivateKey(alias: String?) = privateKey
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = null
  }

  // adb doesn't check the phone's certificate either: pairing is protected by the code, mixed
  // with this TLS session's exported key, and the connection by the key the phone stored.
  private object AcceptAny : X509ExtendedTrustManager() {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {}
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {}
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {}
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {}
    override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
  }

  /** A minimal X.509 v3 certificate, signed by its own key, written out in DER by hand. */
  private fun selfSigned(): X509Certificate {
    val sha256WithRsa = seq(byteArrayOf(0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b), byteArrayOf(0x05, 0x00))
    val name = seq(tlv(0x31, seq(byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03), tlv(0x0c, "Kemanda".toByteArray()))))
    val validity = seq(tlv(0x17, "250101000000Z".toByteArray()), tlv(0x17, "491231235959Z".toByteArray()))
    val tbs = seq(
        tlv(0xa0, byteArrayOf(0x02, 0x01, 0x02)), // version 3
        byteArrayOf(0x02, 0x01, 0x01), // serial 1
        sha256WithRsa, name, validity, name, publicKey.encoded)
    val sig = Signature.getInstance("SHA256withRSA").run { initSign(privateKey); update(tbs); sign() }
    val der = seq(tbs, sha256WithRsa, tlv(0x03, byteArrayOf(0) + sig))
    return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
  }

  companion object {
    private const val ALIAS = "adb"

    /** Loads the key from [dir], or makes and saves one the first time. */
    fun load(dir: File): AdbKey {
      val priv = File(dir, "adbkey")
      val pub = File(dir, "adbkey.x509")
      val kf = KeyFactory.getInstance("RSA")
      if (priv.exists() && pub.exists()) {
        return AdbKey(kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes())),
            kf.generatePublic(X509EncodedKeySpec(pub.readBytes())) as RSAPublicKey)
      }
      val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
      priv.writeBytes(kp.private.encoded)
      pub.writeBytes(kp.public.encoded)
      return AdbKey(kp.private, kp.public as RSAPublicKey)
    }

    private fun le(v: BigInteger, size: Int): ByteArray {
      val be = v.toByteArray()
      val out = ByteArray(size)
      for (i in 0 until minOf(size, be.size)) out[i] = be[be.size - 1 - i]
      return out
    }

    private fun len(n: Int): ByteArray = when {
      n < 0x80 -> byteArrayOf(n.toByte())
      n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
      else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }

    private fun tlv(tag: Int, body: ByteArray) = byteArrayOf(tag.toByte()) + len(body.size) + body

    private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
  }
}
