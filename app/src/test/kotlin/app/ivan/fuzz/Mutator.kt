package app.ivan.fuzz

import kotlin.random.Random

/** Copy of the core test Mutator (test sources are not shared between modules).
 *
 * Small mutation fuzzer for untrusted files: byte flips, cut/duplicated/inserted ranges and "interesting" tokens
 * (numbers at their limits, XML specials). Deterministic per seed – a failure names its seed and iteration.
 */
class Mutator(seed: Long) {
    val random = Random(seed)

    fun mutate(input: ByteArray, rounds: Int = 1 + random.nextInt(4)): ByteArray {
        var b = input
        repeat(rounds) { b = once(b) }
        return b
    }

    private fun once(b: ByteArray): ByteArray {
        if (b.isEmpty()) return TOKENS.random(random).toByteArray()
        val i = random.nextInt(b.size)
        return when (random.nextInt(7)) {
            0 -> b.copyOf().also { it[i] = (it[i].toInt() xor (1 shl random.nextInt(8))).toByte() }
            1 -> b.copyOf().also { it[i] = random.nextInt(256).toByte() }
            2 -> { val n = random.nextInt(1, minOf(64, b.size - i) + 1); b.copyOfRange(0, i) + b.copyOfRange(i + n, b.size) }
            3 -> { val n = random.nextInt(1, minOf(256, b.size - i) + 1); val r = b.copyOfRange(i, i + n); b.copyOfRange(0, i) + r + r + b.copyOfRange(i, b.size).drop(n).toByteArray() }
            4 -> b.copyOfRange(0, i) + TOKENS.random(random).toByteArray() + b.copyOfRange(i, b.size)
            5 -> replaceNumber(b)
            else -> b.copyOfRange(0, i) // truncated
        }
    }

    /** Replaces one number in the text by a limit value. */
    private fun replaceNumber(b: ByteArray): ByteArray {
        val s = String(b, Charsets.ISO_8859_1)
        val numbers = NUMBER.findAll(s).toList()
        if (numbers.isEmpty()) return b
        val m = numbers.random(random)
        return (s.substring(0, m.range.first) + NUMBERS.random(random) + s.substring(m.range.last + 1)).toByteArray(Charsets.ISO_8859_1)
    }

    companion object {
        private val NUMBER = Regex("-?\\d+(\\.\\d+)?")
        val NUMBERS = listOf("NaN", "Infinity", "-Infinity", "1e309", "-1e309", "1e-320", "0", "-0", "90", "-90", "180", "-180",
            "90.0000001", "180.0000001", "9223372036854775807", "-9223372036854775808", "4.9E-324", "1.7976931348623157E308", "", " ", "0x10")
        val TOKENS = listOf("<", ">", "&", "&amp;", "&#0;", "&#xFFFF;", "]]>", "<![CDATA[", "<!--", "-->", "\"", "'", "\u0000",
            "<trkpt lat=\"1\" lon=\"1\"/>", "</trkseg>", "<trkseg>", "<trk>", "</trk>", "<ele>NaN</ele>", "<time>x</time>",
            "<?xml version=\"1.0\"?>", "<!DOCTYPE gpx [<!ENTITY a \"aaaaaaaaaa\">]>", "&a;", "﻿", "\uD800", "é", "𝄞") + NUMBERS
    }
}
