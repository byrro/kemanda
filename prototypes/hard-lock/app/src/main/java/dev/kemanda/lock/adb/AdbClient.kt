// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock.adb

import android.net.ssl.SSLSockets
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/**
 * A tiny adb client for talking to this phone's own Wireless debugging: pair with a code, then
 * run a shell command. Written from AOSP's adb sources (Apache 2.0) as the spec:
 * `pairing_connection/pairing_connection.cpp`, `pairing_auth/`, `tls/tls_connection.cpp`
 * and the message format in `adb.h`.
 */
object AdbClient {
  const val LOOPBACK = "127.0.0.1"

  /**
   * Pairs with the pairing port shown in Settings ("Pair device with pairing code"). Throws if
   * the code is wrong: the phone then can't decrypt our key and drops the connection.
   */
  fun pair(port: Int, code: String, key: AdbKey, name: String) {
    Socket().use { raw ->
      raw.connect(InetSocketAddress(LOOPBACK, port), 3000)
      raw.soTimeout = 15_000
      val s = key.tlsContext().socketFactory.createSocket(raw, LOOPBACK, port, true) as SSLSocket
      s.enabledProtocols = arrayOf("TLSv1.3")
      s.startHandshake()
      // Ties the code to this TLS session, so nobody in the middle can reuse it.
      val exported = SSLSockets.exportKeyingMaterial(s, "adb-label\u0000", null, 64)
          ?: throw IOException("TLS key export failed")
      val spake = Spake2Client(code.toByteArray() + exported)
      val out = s.outputStream
      val inp = DataInputStream(s.inputStream)

      writePacket(out, SPAKE2_MSG, spake.message)
      val shared = spake.finish(readPacket(inp, SPAKE2_MSG)) ?: throw IOException("bad SPAKE2 message")
      val aesKey = hkdfSha256(shared, "adb pairing_auth aes-128-gcm key".toByteArray(), 16)

      // PeerInfo: a type byte (0 = RSA public key) and 8191 bytes of NUL-padded key text.
      val info = ByteArray(PEER_INFO_SIZE)
      val text = key.adbPublicKey(name).toByteArray()
      System.arraycopy(text, 0, info, 1, minOf(text.size, PEER_INFO_SIZE - 2))
      writePacket(out, PEER_INFO, gcm(Cipher.ENCRYPT_MODE, aesKey, info))
      val theirs = try {
        readPacket(inp, PEER_INFO)
      } catch (e: IOException) {
        throw IOException("the phone closed the connection (wrong code?)", e)
      }
      val plain = gcm(Cipher.DECRYPT_MODE, aesKey, theirs)
      if (plain.size != PEER_INFO_SIZE) throw IOException("odd peer info size ${plain.size}")
    }
  }

  /** Runs [command] through adb's `shell:` service and returns what it printed. */
  fun shell(port: Int, key: AdbKey, command: String, timeoutMs: Int = 30_000): String {
    Socket().use { raw ->
      raw.connect(InetSocketAddress(LOOPBACK, port), 3000)
      raw.soTimeout = timeoutMs
      var inp: InputStream = raw.inputStream
      var out: OutputStream = raw.outputStream
      send(out, A_CNXN, A_VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray())
      var m = read(inp)
      if (m.cmd == A_STLS) {
        // Wireless debugging always asks for TLS; the phone checks our certificate's key
        // against the keys it stored when pairing.
        send(out, A_STLS, A_STLS_VERSION, 0, ByteArray(0))
        val s = key.tlsContext().socketFactory.createSocket(raw, LOOPBACK, port, true) as SSLSocket
        s.enabledProtocols = arrayOf("TLSv1.3")
        s.startHandshake()
        inp = s.inputStream
        out = s.outputStream
        m = try {
          read(inp)
        } catch (e: IOException) {
          throw IOException("the phone refused our key (not paired?)", e)
        }
      }
      if (m.cmd != A_CNXN) throw IOException("expected CNXN, got ${tag(m.cmd)}")

      send(out, A_OPEN, LOCAL_ID, 0, "shell:$command\u0000".toByteArray())
      val output = ByteArrayOutputStream()
      while (true) {
        m = read(inp)
        when (m.cmd) {
          A_OKAY -> {}
          A_WRTE -> {
            output.write(m.data)
            send(out, A_OKAY, LOCAL_ID, m.arg0, ByteArray(0))
          }
          A_CLSE -> {
            runCatching { send(out, A_CLSE, LOCAL_ID, m.arg0, ByteArray(0)) }
            return output.toString(Charsets.UTF_8.name())
          }
          else -> throw IOException("unexpected ${tag(m.cmd)}")
        }
      }
    }
  }

  /**
   * True if [port] on this phone answers like adbd's TLS port: a CNXN gets an STLS back.
   * Used when mDNS isn't available; harmless for other servers.
   */
  fun isConnectPort(port: Int): Boolean = runCatching {
    Socket().use { s ->
      s.connect(InetSocketAddress(LOOPBACK, port), 300)
      s.soTimeout = 1000
      send(s.outputStream, A_CNXN, A_VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray())
      read(s.getInputStream()).cmd == A_STLS
    }
  }.getOrDefault(false)

  /** Open TCP ports on loopback in [range], found by trying to connect to each. */
  fun openLoopbackPorts(range: IntRange = 32768..60999, skip: Set<Int> = emptySet()): List<Int> {
    val pool = Executors.newFixedThreadPool(128)
    try {
      val tasks = range.filter { it !in skip }.map { port ->
        pool.submit<Int?> {
          runCatching { Socket().use { it.connect(InetSocketAddress(LOOPBACK, port), 200); port } }.getOrNull()
        }
      }
      return tasks.mapNotNull { it.get() }
    } finally {
      pool.shutdownNow()
      pool.awaitTermination(2, TimeUnit.SECONDS)
    }
  }

  // ---- pairing packets ----

  private const val PEER_INFO_SIZE = 8192
  private const val SPAKE2_MSG = 0
  private const val PEER_INFO = 1

  private fun writePacket(out: OutputStream, type: Int, payload: ByteArray) {
    val h = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
    h.put(1).put(type.toByte()).putInt(payload.size) // version 1, type, size
    out.write(h.array() + payload)
    out.flush()
  }

  private fun readPacket(inp: DataInputStream, type: Int): ByteArray {
    val h = ByteArray(6).also { inp.readFully(it) }
    val size = ByteBuffer.wrap(h, 2, 4).order(ByteOrder.BIG_ENDIAN).int
    if (h[0].toInt() != 1 || h[1].toInt() != type || size <= 0 || size > 2 * PEER_INFO_SIZE) {
      throw IOException("bad pairing packet header ${h.joinToString(" ") { "%02x".format(it) }}")
    }
    return ByteArray(size).also { inp.readFully(it) }
  }

  private fun hkdfSha256(ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256")) // no salt: 32 zero bytes
    val prk = mac.doFinal(ikm)
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    return mac.doFinal(info + byteArrayOf(1)).copyOf(length)
  }

  // Each side encrypts exactly one message, so the nonce (a little-endian counter) is all zeros.
  private fun gcm(mode: Int, key: ByteArray, data: ByteArray): ByteArray =
      Cipher.getInstance("AES/GCM/NoPadding").run {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12)))
        doFinal(data)
      }

  // ---- adb messages ----

  private const val A_CNXN = 0x4e584e43
  private const val A_OPEN = 0x4e45504f
  private const val A_OKAY = 0x59414b4f
  private const val A_CLSE = 0x45534c43
  private const val A_WRTE = 0x45545257
  private const val A_STLS = 0x534c5453
  private const val A_VERSION = 0x01000001
  private const val A_STLS_VERSION = 0x01000000
  private const val MAX_PAYLOAD = 1024 * 1024
  private const val LOCAL_ID = 1

  private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

  private fun tag(cmd: Int) = String(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(cmd).array())

  private fun send(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
    val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
    b.putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.size)
    b.putInt(data.sumOf { it.toInt() and 0xff }).putInt(cmd.inv()).put(data)
    out.write(b.array())
    out.flush()
  }

  private fun read(inp: InputStream): Msg {
    val d = DataInputStream(inp)
    val h = ByteArray(24).also { d.readFully(it) }
    val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
    val cmd = b.int
    val arg0 = b.int
    val arg1 = b.int
    val len = b.int
    if (len < 0 || len > MAX_PAYLOAD) throw IOException("bad adb message length $len")
    return Msg(cmd, arg0, arg1, ByteArray(len).also { d.readFully(it) })
  }
}
