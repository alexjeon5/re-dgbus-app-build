package net.hanggok.dgbus.crypto

import net.hanggok.dgbus.platform.secureRandomBytes

/**
 * Opening side of NaCl `crypto_box` (X25519, XSalsa20, Poly1305), a port of the public domain TweetNaCl.
 * Used only for the Cloudflare Access login transfer: no platform API offers XSalsa20.
 */
internal object NaclBox {
    const val KEY_BYTES = 32
    const val NONCE_BYTES = 24
    private const val TAG_BYTES = 16

    class KeyPair(val publicKey: ByteArray, val secretKey: ByteArray)

    fun keyPair(secretKey: ByteArray = secureRandomBytes(KEY_BYTES)): KeyPair =
        KeyPair(scalarMult(secretKey, ByteArray(KEY_BYTES).also { it[0] = 9 }), secretKey)

    /** The plain text of [box] (tag first), or null when it is not authentic. */
    fun open(box: ByteArray, nonce: ByteArray, senderPublicKey: ByteArray, secretKey: ByteArray): ByteArray? {
        require(nonce.size == NONCE_BYTES && senderPublicKey.size == KEY_BYTES && secretKey.size == KEY_BYTES)
        if (box.size < TAG_BYTES) return null
        val shared = hsalsa20(ByteArray(16), scalarMult(secretKey, senderPublicKey))
        val streamKey = hsalsa20(nonce.copyOf(16), shared)
        val stream = salsa20(streamKey, nonce.copyOfRange(16, 24), KEY_BYTES + box.size - TAG_BYTES)
        val cipher = box.copyOfRange(TAG_BYTES, box.size)
        val tag = poly1305(cipher, stream.copyOf(KEY_BYTES))
        var diff = 0
        for (i in 0 until TAG_BYTES) diff = diff or (tag[i].toInt() xor box[i].toInt())
        if (diff != 0) return null
        return ByteArray(cipher.size) { (cipher[it].toInt() xor stream[KEY_BYTES + it].toInt()).toByte() }
    }

    // --- Salsa20 ---

    private val SIGMA = "expand 32-byte k".encodeToByteArray()

    private fun load(b: ByteArray, i: Int): Int =
        (b[i].toInt() and 255) or ((b[i + 1].toInt() and 255) shl 8) or
            ((b[i + 2].toInt() and 255) shl 16) or ((b[i + 3].toInt() and 255) shl 24)

    private fun store(b: ByteArray, i: Int, v: Int) {
        for (k in 0..3) b[i + k] = (v ushr (8 * k)).toByte()
    }

    private fun initial(input: ByteArray, key: ByteArray) = IntArray(16).also { x ->
        for (i in 0..3) {
            x[5 * i] = load(SIGMA, 4 * i)
            x[1 + i] = load(key, 4 * i)
            x[6 + i] = load(input, 4 * i)
            x[11 + i] = load(key, 16 + 4 * i)
        }
    }

    private fun rounds(x: IntArray) {
        fun quarter(a: Int, b: Int, c: Int, d: Int) {
            x[b] = x[b] xor (x[a] + x[d]).rotateLeft(7)
            x[c] = x[c] xor (x[b] + x[a]).rotateLeft(9)
            x[d] = x[d] xor (x[c] + x[b]).rotateLeft(13)
            x[a] = x[a] xor (x[d] + x[c]).rotateLeft(18)
        }
        repeat(10) {
            quarter(0, 4, 8, 12); quarter(5, 9, 13, 1); quarter(10, 14, 2, 6); quarter(15, 3, 7, 11)
            quarter(0, 1, 2, 3); quarter(5, 6, 7, 4); quarter(10, 11, 8, 9); quarter(15, 12, 13, 14)
        }
    }

    private fun hsalsa20(input: ByteArray, key: ByteArray): ByteArray {
        val x = initial(input, key)
        rounds(x)
        val out = ByteArray(32)
        for (i in 0..3) {
            store(out, 4 * i, x[5 * i])
            store(out, 16 + 4 * i, x[6 + i])
        }
        return out
    }

    private fun salsa20(key: ByteArray, nonce: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length)
        val input = nonce.copyOf(16)
        val block = ByteArray(64)
        for (n in 0 until (length + 63) / 64) {
            store(input, 8, n)
            val start = initial(input, key)
            val x = start.copyOf()
            rounds(x)
            for (i in 0..15) store(block, 4 * i, x[i] + start[i])
            block.copyInto(out, 64 * n, 0, minOf(64, length - 64 * n))
        }
        return out
    }

    // --- Poly1305 (one byte per limb) ---

    private val MINUS_P = IntArray(17).also { it[0] = 5; it[16] = 252 }

    private fun add(h: IntArray, c: IntArray) {
        var u = 0
        for (j in 0..16) {
            u += h[j] + c[j]
            h[j] = u and 255
            u = u ushr 8
        }
    }

    private fun poly1305(m: ByteArray, key: ByteArray): ByteArray {
        val r = IntArray(17)
        val h = IntArray(17)
        for (j in 0..15) r[j] = key[j].toInt() and 255
        for (j in intArrayOf(3, 7, 11, 15)) r[j] = r[j] and 15
        for (j in intArrayOf(4, 8, 12)) r[j] = r[j] and 252
        var pos = 0
        while (pos < m.size) {
            val n = minOf(16, m.size - pos)
            val c = IntArray(17)
            for (j in 0 until n) c[j] = m[pos + j].toInt() and 255
            c[n] = 1
            pos += n
            add(h, c)
            val x = IntArray(17)
            for (i in 0..16) for (j in 0..16) x[i] += h[j] * (if (j <= i) r[i - j] else 320 * r[i + 17 - j])
            var u = 0
            for (j in 0..15) {
                u += x[j]
                h[j] = u and 255
                u = u ushr 8
            }
            u += x[16]
            h[16] = u and 3
            u = 5 * (u ushr 2)
            for (j in 0..15) {
                u += h[j]
                h[j] = u and 255
                u = u ushr 8
            }
            h[16] += u
        }
        val g = h.copyOf()
        add(h, MINUS_P)
        val s = -(h[16] ushr 7)
        for (j in 0..16) h[j] = h[j] xor (s and (g[j] xor h[j]))
        val pad = IntArray(17)
        for (j in 0..15) pad[j] = key[j + 16].toInt() and 255
        add(h, pad)
        return ByteArray(16) { h[it].toByte() }
    }

    // --- X25519 (16 limbs of 16 bits) ---

    private val A24 = LongArray(16).also { it[0] = 0xdb41; it[1] = 1 }

    private fun carry(o: LongArray) {
        for (i in 0..15) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }

    private fun swap(p: LongArray, q: LongArray, bit: Int) {
        val c = (bit - 1).toLong().inv()
        for (i in 0..15) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun plus(a: LongArray, b: LongArray) = LongArray(16) { a[it] + b[it] }
    private fun minus(a: LongArray, b: LongArray) = LongArray(16) { a[it] - b[it] }

    private fun times(a: LongArray, b: LongArray): LongArray {
        val t = LongArray(31)
        for (i in 0..15) for (j in 0..15) t[i + j] += a[i] * b[j]
        for (i in 0..14) t[i] += 38 * t[i + 16]
        return t.copyOf(16).also { carry(it); carry(it) }
    }

    private fun inverse(a: LongArray): LongArray {
        var c = a
        for (i in 253 downTo 0) {
            c = times(c, c)
            if (i != 2 && i != 4) c = times(c, a)
        }
        return c
    }

    private fun pack(n: LongArray): ByteArray {
        val t = n.copyOf()
        repeat(3) { carry(t) }
        repeat(2) {
            val m = LongArray(16)
            m[0] = t[0] - 0xffed
            for (i in 1..14) {
                m[i] = t[i] - 0xffff - ((m[i - 1] shr 16) and 1)
                m[i - 1] = m[i - 1] and 0xffff
            }
            m[15] = t[15] - 0x7fff - ((m[14] shr 16) and 1)
            val borrow = ((m[15] shr 16) and 1).toInt()
            m[14] = m[14] and 0xffff
            swap(t, m, 1 - borrow)
        }
        return ByteArray(32) { (t[it / 2] shr (8 * (it % 2))).toByte() }
    }

    internal fun scalarMult(n: ByteArray, p: ByteArray): ByteArray {
        val z = n.copyOf()
        z[31] = ((n[31].toInt() and 127) or 64).toByte()
        z[0] = (n[0].toInt() and 248).toByte()
        val x = LongArray(16) { (p[2 * it].toLong() and 255) + ((p[2 * it + 1].toLong() and 255) shl 8) }
        x[15] = x[15] and 0x7fff
        var a = LongArray(16).also { it[0] = 1 }
        var b = x.copyOf()
        var c = LongArray(16)
        var d = LongArray(16).also { it[0] = 1 }
        for (i in 254 downTo 0) {
            val r = ((z[i ushr 3].toInt() and 255) ushr (i and 7)) and 1
            swap(a, b, r)
            swap(c, d, r)
            var e = plus(a, c)
            a = minus(a, c)
            c = plus(b, d)
            b = minus(b, d)
            d = times(e, e)
            val f = times(a, a)
            a = times(c, a)
            c = times(b, e)
            e = plus(a, c)
            a = minus(a, c)
            b = times(a, a)
            c = minus(d, f)
            a = times(c, A24)
            a = plus(a, d)
            c = times(c, a)
            a = times(d, f)
            d = times(b, x)
            b = times(e, e)
            swap(a, b, r)
            swap(c, d, r)
        }
        return pack(times(a, inverse(c)))
    }
}
