// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock.adb

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The client side of BoringSSL's SPAKE2 over edwards25519, which adb's wireless pairing uses.
 * Written from BoringSSL's `crypto/curve25519/spake25519.cc` (Apache 2.0) as the spec, with
 * plain [BigInteger] math. It's slow next to BoringSSL (milliseconds, not microseconds), which
 * doesn't matter for one pairing, and it isn't constant-time, which doesn't matter either: the
 * secret is a one-time code that's only valid while the pairing dialog is open.
 */
class Spake2Client(password: ByteArray, random: SecureRandom = SecureRandom()) {
  private val privateKey: BigInteger
  private val passwordScalar: BigInteger
  private val passwordHash: ByteArray = MessageDigest.getInstance("SHA-512").digest(password)

  /** Our 32-byte message for the server. */
  val message: ByteArray

  init {
    // A random scalar, times the cofactor 8 so the peer's small-order part drops out later.
    val tmp = ByteArray(64).also { random.nextBytes(it) }
    privateKey = leInt(tmp).mod(Ed.L).shiftLeft(3)

    // BoringSSL forgot to clear the cofactor of the password scalar and, to stay compatible,
    // adds multiples of the group order until it's a multiple of 8. M and N aren't in the
    // prime-order subgroup, so this changes the result and has to be copied exactly.
    var s = leInt(passwordHash).mod(Ed.L)
    if (s.testBit(0)) s = s.add(Ed.L)
    if (s.testBit(1)) s = s.add(Ed.L.shiftLeft(1))
    if (s.testBit(2)) s = s.add(Ed.L.shiftLeft(2))
    passwordScalar = s

    // The client is "alice": it masks with M and unmasks the server's message with N.
    message = Ed.B.times(privateKey).plus(M.times(passwordScalar)).encode()
  }

  /** Takes the server's message and returns the 64-byte shared key, or null if it's not a point. */
  fun finish(theirs: ByteArray): ByteArray? {
    if (theirs.size != 32) return null
    val q = Ed.Point.decode(theirs) ?: return null
    val shared = q.plus(N.times(passwordScalar).negate()).times(privateKey).encode()
    val sha = MessageDigest.getInstance("SHA-512")
    fun put(b: ByteArray) {
      var n = b.size.toLong()
      repeat(8) { sha.update((n and 0xff).toByte()); n = n shr 8 }
      sha.update(b)
    }
    put(CLIENT_NAME)
    put(SERVER_NAME)
    put(message)
    put(theirs)
    put(shared)
    put(passwordHash)
    return sha.digest()
  }

  companion object {
    // adb passes sizeof() of these C strings, so the trailing NUL is part of each name.
    internal val CLIENT_NAME = "adb pair client\u0000".toByteArray()
    internal val SERVER_NAME = "adb pair server\u0000".toByteArray()

    // The first entries of BoringSSL's kSpakeMSmallPrecomp and kSpakeNSmallPrecomp: x then y,
    // little-endian.
    internal val M = Ed.Point.affine(
        "c8a663c597f1ee40ab6242ee256f326c752ca7d3bd323b1e119cbd04a9786f45",
        "5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")
    internal val N = Ed.Point.affine(
        "201bc5b343177110441e73b3ae3fbf9ff544c8138fd101c28a1a6dea4d005d6e",
        "10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")

    fun leInt(b: ByteArray) = BigInteger(1, b.reversedArray())
  }
}

/** Just enough edwards25519 for SPAKE2: add, negate, multiply, encode and decode points. */
object Ed {
  val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
  val L: BigInteger = BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))
  private val D: BigInteger = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
  private val D2: BigInteger = D.shiftLeft(1).mod(P)
  private val SQRT_M1: BigInteger = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

  val B: Point = Point.affine(
      BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202"),
      BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960"))

  /** Extended coordinates: x = X/Z, y = Y/Z, x*y = T/Z. */
  class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
    fun plus(o: Point): Point {
      // add-2008-hwcd-3, unified, so it also doubles.
      val a = y.subtract(x).multiply(o.y.subtract(o.x)).mod(P)
      val b = y.add(x).multiply(o.y.add(o.x)).mod(P)
      val c = t.multiply(D2).multiply(o.t).mod(P)
      val d = z.shiftLeft(1).multiply(o.z).mod(P)
      val e = b.subtract(a)
      val f = d.subtract(c)
      val g = d.add(c)
      val h = b.add(a)
      return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    fun negate() = Point(P.subtract(x).mod(P), y, z, P.subtract(t).mod(P))

    /** k times this point, for any k >= 0 (not reduced mod L: M and N have small-order parts). */
    fun times(k: BigInteger): Point {
      var r = IDENTITY
      for (i in k.bitLength() - 1 downTo 0) {
        r = r.plus(r)
        if (k.testBit(i)) r = r.plus(this)
      }
      return r
    }

    fun encode(): ByteArray {
      val zi = z.modInverse(P)
      val ax = x.multiply(zi).mod(P)
      val ay = y.multiply(zi).mod(P)
      val out = ByteArray(32)
      val yb = ay.toByteArray().reversedArray() // little-endian, maybe with a sign byte at the end
      System.arraycopy(yb, 0, out, 0, minOf(32, yb.size))
      if (ax.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
      return out
    }

    companion object {
      val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

      fun affine(x: BigInteger, y: BigInteger) = Point(x, y, BigInteger.ONE, x.multiply(y).mod(P))

      fun affine(xHexLe: String, yHexLe: String) = affine(leHex(xHexLe), leHex(yHexLe))

      private fun leHex(h: String) = Spake2Client.leInt(h.chunked(2).map { it.toInt(16).toByte() }.toByteArray())

      fun decode(s: ByteArray): Point? {
        val sign = (s[31].toInt() shr 7) and 1
        val yb = s.copyOf().also { it[31] = (it[31].toInt() and 0x7f).toByte() }
        val y = Spake2Client.leInt(yb).mod(P)
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val x2 = u.multiply(v.modInverse(P)).mod(P)
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) {
          x = x.multiply(SQRT_M1).mod(P)
          if (x.multiply(x).subtract(x2).mod(P).signum() != 0) return null
        }
        if ((if (x.testBit(0)) 1 else 0) != sign) x = P.subtract(x).mod(P)
        return affine(x, y)
      }
    }
  }
}
