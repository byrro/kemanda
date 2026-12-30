// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock.adb

import java.math.BigInteger
import java.nio.file.Files
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class Spake2Test {
  private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

  @Test fun basePointEncodes() {
    assertArrayEquals(hex("58" + "66".repeat(31)), Ed.B.encode())
  }

  /** RFC 8032, test 1: the public key is the clamped hash of the secret, times B. */
  @Test fun ed25519PublicKey() {
    val h = MessageDigest.getInstance("SHA-512").digest(hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"))
    h[0] = (h[0].toInt() and 248).toByte()
    h[31] = ((h[31].toInt() and 127) or 64).toByte()
    val a = Spake2Client.leInt(h.copyOf(32))
    assertArrayEquals(hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"), Ed.B.times(a).encode())
  }

  @Test fun decodeRoundTrips() {
    for (p in listOf(Ed.B, Spake2Client.M, Spake2Client.N, Ed.B.times(BigInteger.valueOf(12345)), Spake2Client.M.times(BigInteger.valueOf(7)))) {
      val e = p.encode()
      assertArrayEquals(e, Ed.Point.decode(e)!!.encode())
    }
  }

  @Test fun mAndNHaveSmallOrderParts() {
    // Why BoringSSL's password-scalar fix-up matters: L*M isn't the identity.
    val id = Ed.Point.IDENTITY.encode()
    assertFalse(id.contentEquals(Spake2Client.M.times(Ed.L).encode()))
    assertArrayEquals(id, Spake2Client.M.times(Ed.L.shiftLeft(3)).encode())
  }

  /** The server ("bob") side, written here only to check both sides agree. */
  private class Bob(password: ByteArray) {
    val priv: BigInteger = Spake2Client.leInt(ByteArray(64).also { SecureRandom().nextBytes(it) }).mod(Ed.L).shiftLeft(3)
    val hash: ByteArray = MessageDigest.getInstance("SHA-512").digest(password)
    val pw: BigInteger = Spake2Client.leInt(hash).mod(Ed.L).let { s0 ->
      var s = s0
      if (s.testBit(0)) s = s.add(Ed.L)
      if (s.testBit(1)) s = s.add(Ed.L.shiftLeft(1))
      if (s.testBit(2)) s = s.add(Ed.L.shiftLeft(2))
      s
    }
    val msg: ByteArray = Ed.B.times(priv).plus(Spake2Client.N.times(pw)).encode()

    fun finish(alice: ByteArray): ByteArray {
      val q = Ed.Point.decode(alice)!!.plus(Spake2Client.M.times(pw).negate())
      val shared = q.times(priv).encode()
      val sha = MessageDigest.getInstance("SHA-512")
      fun put(b: ByteArray) {
        var n = b.size.toLong()
        repeat(8) { sha.update((n and 0xff).toByte()); n = n shr 8 }
        sha.update(b)
      }
      put(Spake2Client.CLIENT_NAME); put(Spake2Client.SERVER_NAME); put(alice); put(msg); put(shared); put(hash)
      return sha.digest()
    }
  }

  @Test fun bothSidesAgree() {
    val pw = "123456".toByteArray() + ByteArray(64) { it.toByte() }
    val alice = Spake2Client(pw)
    val bob = Bob(pw)
    assertArrayEquals(bob.finish(alice.message), alice.finish(bob.msg))
  }

  @Test fun wrongCodeDisagrees() {
    val alice = Spake2Client("123456".toByteArray())
    val bob = Bob("654321".toByteArray())
    assertFalse(bob.finish(alice.message).contentEquals(alice.finish(bob.msg)))
  }

  @Test fun adbKeyFormat() {
    val key = AdbKey.load(Files.createTempDirectory("adbkey").toFile())
    val text = key.adbPublicKey("Kemanda")
    val raw = Base64.getDecoder().decode(text.substringBefore(' '))
    assertEquals(524, raw.size)
    assertEquals("Kemanda", text.substringAfter(' '))
    assertNotNull(key.certificate)
    key.certificate.verify(key.publicKey)
    assertEquals(key.publicKey, key.certificate.publicKey)
  }
}
