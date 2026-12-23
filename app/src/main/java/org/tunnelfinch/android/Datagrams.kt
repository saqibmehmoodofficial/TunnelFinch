package org.tunnelfinch.android

import java.io.*

/** Hev command 5 lives only on the authenticated local socket. External SOCKS5
 * relays see standard RFC 1928 UDP ASSOCIATE and unfragmented UDP packets. */
internal class DatagramFrame(val address: ByteArray, val body: ByteArray) {
    val destination: Pair<String, Int>
    init {
        val input = DataInputStream(address.inputStream())
        destination = readTarget(input)
        if (input.available() != 0 || destination.second == 0 || !validHost(destination.first))
            throw IOException("Invalid datagram target")
    }
    fun write(out: OutputStream) {
        out.write(byteArrayOf((body.size shr 8).toByte(), body.size.toByte(), (3 + address.size).toByte()) + address + body)
    }
    fun packet() = ByteArray(3) + address + body

    companion object {
        fun read(input: DataInputStream): DatagramFrame {
            val size = input.readUnsignedShort()
            val length = input.readUnsignedByte() - 3
            if (length < 4 || size + length > 65504) throw IOException("Invalid UDP frame")
            return DatagramFrame(ByteArray(length).also(input::readFully), ByteArray(size).also(input::readFully))
        }

        fun reply(data: ByteArray, size: Int): DatagramFrame? {
            if (size !in 10..data.size || data[0].toInt() != 0 || data[1].toInt() != 0 || data[2].toInt() != 0) return null
            val end = when (data[3].toInt()) {
                1 -> 10
                4 -> 22
                3 -> 7 + (data[4].toInt() and 255)
                else -> return null
            }
            if (end > 255 || end > size) return null
            return runCatching { DatagramFrame(data.copyOfRange(3, end), data.copyOfRange(end, size)) }.getOrNull()
        }
    }
}
