package com.sarada.tvremote.direct

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Minimal Protobuf wire reader/writer and Android TV Remote v2 message codec. */
object ProtoWire {
    fun writeVarint(out: OutputStream, value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        out.write((v and 0x7FL).toInt())
    }

    fun readVarint(input: InputStream): Long? {
        var shift = 0
        var result = 0L
        while (shift < 64) {
            val b = input.read()
            if (b < 0) return if (shift == 0) null else throw java.io.EOFException("Truncated varint")
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw IllegalStateException("Malformed varint")
    }

    fun readLengthDelimitedFrame(input: InputStream): ByteArray? {
        val len = readVarint(input)?.toInt() ?: return null
        if (len <= 0 || len > 1024 * 1024) return ByteArray(0)
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) throw java.io.EOFException("Truncated protobuf frame")
            off += n
        }
        return buf
    }

    fun writeLengthDelimitedFrame(out: OutputStream, payload: ByteArray) {
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        out.flush()
    }

    fun fieldVarint(field: Int, value: Long): ByteArray = ByteArrayOutputStream().apply {
        writeVarint(this, ((field shl 3) or 0).toLong())
        writeVarint(this, value)
    }.toByteArray()

    fun fieldBytes(field: Int, bytes: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        writeVarint(this, ((field shl 3) or 2).toLong())
        writeVarint(this, bytes.size.toLong())
        write(bytes)
    }.toByteArray()

    fun fieldString(field: Int, value: String): ByteArray =
        fieldBytes(field, value.toByteArray(Charsets.UTF_8))

    fun concat(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        for (p in parts) write(p)
    }.toByteArray()

    data class WireField(
        val field: Int,
        val wireType: Int,
        val varint: Long = 0L,
        val bytes: ByteArray = ByteArray(0),
    )

    fun parseFields(payload: ByteArray): List<WireField> {
        val list = mutableListOf<WireField>()
        var idx = 0
        fun readV(): Long {
            var shift = 0
            var res = 0L
            while (idx < payload.size && shift < 64) {
                val b = payload[idx++].toInt() and 0xFF
                res = res or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
            return res
        }

        while (idx < payload.size) {
            val tag = readV().toInt()
            val field = tag ushr 3
            val wt = tag and 0x07
            when (wt) {
                0 -> list.add(WireField(field, wt, varint = readV()))
                1 -> {
                    val end = minOf(idx + 8, payload.size)
                    idx = end
                    list.add(WireField(field, wt))
                }
                2 -> {
                    val len = readV().toInt().coerceAtLeast(0)
                    val end = minOf(idx + len, payload.size)
                    val slice = payload.copyOfRange(idx, end)
                    idx = end
                    list.add(WireField(field, wt, bytes = slice))
                }
                5 -> {
                    idx = minOf(idx + 4, payload.size)
                    list.add(WireField(field, wt))
                }
                else -> return list
            }
        }
        return list
    }

    // Pairing OuterMessage builders
    fun outerPairingRequest(clientName: String): ByteArray {
        val req = concat(fieldString(1, "atvremote"), fieldString(2, clientName))
        return concat(fieldVarint(1, 2), fieldVarint(2, 200), fieldBytes(10, req))
    }

    fun outerOptionsHexInput(): ByteArray {
        val enc = concat(fieldVarint(1, 3), fieldVarint(2, 6)) // ENCODING_TYPE_HEXADECIMAL=3, length=6
        val opts = concat(fieldBytes(1, enc), fieldVarint(3, 1)) // ROLE_TYPE_INPUT=1
        return concat(fieldVarint(1, 2), fieldVarint(2, 200), fieldBytes(20, opts))
    }

    fun outerConfigHexInput(): ByteArray {
        val enc = concat(fieldVarint(1, 3), fieldVarint(2, 6))
        val cfg = concat(fieldBytes(1, enc), fieldVarint(2, 1))
        return concat(fieldVarint(1, 2), fieldVarint(2, 200), fieldBytes(30, cfg))
    }

    fun outerSecret(secretBytes: ByteArray): ByteArray {
        val sec = fieldBytes(1, secretBytes)
        return concat(fieldVarint(1, 2), fieldVarint(2, 200), fieldBytes(40, sec))
    }

    // RemoteMessage builders
    fun remoteConfigure(features: Long): ByteArray {
        val devInfo = concat(
            fieldVarint(3, 1), // unknown1
            fieldString(4, "1"), // unknown2
            fieldString(5, "atvremote"), // package_name
            fieldString(6, "1.0.0"), // app_version
        )
        val cfg = concat(fieldVarint(1, features), fieldBytes(2, devInfo))
        return fieldBytes(1, cfg)
    }

    fun remoteSetActive(features: Long): ByteArray = fieldBytes(2, fieldVarint(1, features))
    fun remotePingResponse(val1: Long): ByteArray = fieldBytes(9, fieldVarint(1, val1))

    fun remoteKeyInject(keyCode: Int, direction: Int = 3): ByteArray {
        val inject = concat(fieldVarint(1, keyCode.toLong()), fieldVarint(2, direction.toLong()))
        return fieldBytes(10, inject)
    }

    fun remoteAppLink(appLink: String): ByteArray =
        fieldBytes(90, fieldString(1, appLink))

    fun remoteImeText(text: String, imeCounter: Long, fieldCounter: Long): ByteArray {
        val imeObj = concat(
            fieldVarint(1, text.length.toLong()),
            fieldVarint(2, text.length.toLong()),
            fieldString(3, text),
        )
        val editInfo = concat(fieldVarint(1, 1), fieldBytes(2, imeObj))
        val batch = concat(
            fieldVarint(1, imeCounter),
            fieldVarint(2, fieldCounter),
            fieldBytes(3, editInfo),
        )
        return fieldBytes(21, batch)
    }

    val KEY_CODES: Map<String, Int> = mapOf(
        "KEYCODE_POWER" to 26,
        "KEYCODE_HOME" to 3,
        "KEYCODE_BACK" to 4,
        "KEYCODE_DPAD_UP" to 19,
        "KEYCODE_DPAD_DOWN" to 20,
        "KEYCODE_DPAD_LEFT" to 21,
        "KEYCODE_DPAD_RIGHT" to 22,
        "KEYCODE_DPAD_CENTER" to 23,
        "KEYCODE_VOLUME_UP" to 24,
        "KEYCODE_VOLUME_DOWN" to 25,
        "KEYCODE_MUTE" to 91,
        "KEYCODE_CHANNEL_UP" to 166,
        "KEYCODE_CHANNEL_DOWN" to 167,
        "KEYCODE_MENU" to 82,
        "KEYCODE_SETTINGS" to 176,
        "KEYCODE_INFO" to 165,
        "KEYCODE_GUIDE" to 172,
        "KEYCODE_CAPTIONS" to 175,
        "KEYCODE_MEDIA_PLAY_PAUSE" to 85,
        "KEYCODE_MEDIA_PREVIOUS" to 88,
        "KEYCODE_MEDIA_NEXT" to 87,
        "KEYCODE_MEDIA_REWIND" to 89,
        "KEYCODE_MEDIA_FAST_FORWARD" to 90,
        "KEYCODE_ALL_APPS" to 284,
        "KEYCODE_ASSIST" to 219,
        "KEYCODE_TV_INPUT" to 178,
        "KEYCODE_TV_INPUT_HDMI_1" to 243,
        "KEYCODE_TV_INPUT_HDMI_2" to 244,
        "KEYCODE_TV_INPUT_HDMI_3" to 245,
        "KEYCODE_TV_INPUT_HDMI_4" to 246,
        "KEYCODE_TV" to 170,
        "KEYCODE_LAST_CHANNEL" to 229,
        "KEYCODE_DEL" to 67,
        "KEYCODE_SPACE" to 62,
        "KEYCODE_ENTER" to 66,
        "KEYCODE_VOLUME_MUTE" to 164,
        "KEYCODE_SEARCH" to 84,
        "KEYCODE_0" to 7,
        "KEYCODE_1" to 8,
        "KEYCODE_2" to 9,
        "KEYCODE_3" to 10,
        "KEYCODE_4" to 11,
        "KEYCODE_5" to 12,
        "KEYCODE_6" to 13,
        "KEYCODE_7" to 14,
        "KEYCODE_8" to 15,
        "KEYCODE_9" to 16,
        "KEYCODE_MEDIA_STOP" to 86,
        "KEYCODE_PROG_RED" to 183,
        "KEYCODE_PROG_GREEN" to 184,
        "KEYCODE_PROG_YELLOW" to 185,
        "KEYCODE_PROG_BLUE" to 186,
    )
}
