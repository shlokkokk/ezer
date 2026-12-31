package com.shlok.ezer.core.engine.sandbox

import java.io.ByteArrayOutputStream

/** Builds tar archives byte by byte, also ones no real program would write. */
internal class TarFixture {
    private val out = ByteArrayOutputStream()

    fun file(name: String, body: String = "x", mode: Int = 420) = entry(name, '0', body.toByteArray(), mode = mode)
    fun folder(name: String, mode: Int = 493) = entry(name, '5', mode = mode)
    fun link(name: String, target: String) = entry(name, '2', target = target)
    fun hard(name: String, target: String) = entry(name, '1', target = target)
    fun pax(vararg fields: Pair<String, String>, type: Char = 'x') = entry("pax", type, fields.joinToString("") { (k, v) -> paxLine(k, v) }.toByteArray())
    fun gnuName(name: String, type: Char = 'L') = entry("././@LongLink", type, name.toByteArray() + 0)

    fun entry(name: String, type: Char, body: ByteArray = ByteArray(0), target: String = "", mode: Int = 420, size: Long = body.size.toLong(), prefix: String = "") = apply {
        val h = ByteArray(512)
        fun put(at: Int, text: ByteArray) = text.copyInto(h, at)
        put(0, name.toByteArray()); put(100, "%07o".format(mode).toByteArray()); put(124, "%011o".format(size).toByteArray())
        h[156] = type.code.toByte(); put(157, target.toByteArray()); put(257, "ustar".toByteArray()); put(263, "00".toByteArray()); put(345, prefix.toByteArray())
        put(148, ByteArray(8) { 32 })
        put(148, "%06o".format(h.sumOf { it.toInt() and 0xFF }).toByteArray() + 0)
        out.write(h); out.write(body); out.write(ByteArray((512 - body.size % 512) % 512))
    }

    fun bytes(): ByteArray = out.toByteArray() + ByteArray(1024)
    fun open(): ByteArray = out.toByteArray()

    private fun paxLine(k: String, v: String): String {
        val rest = " $k=$v\n"
        var n = rest.toByteArray().size + 1
        while (n.toString().length + rest.toByteArray().size != n) n++
        return "$n$rest"
    }
}
