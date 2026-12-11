package com.nfcgo.app.nfc

fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }

fun String.hexToBytes(): ByteArray {
    val clean = filter { it.isLetterOrDigit() }
    val len = clean.length
    val out = ByteArray(len / 2)
    for (i in 0 until len step 2) {
        out[i / 2] = ((Character.digit(clean[i], 16) shl 4) + Character.digit(clean[i + 1], 16)).toByte()
    }
    return out
}

fun String.spacedHex(): String = if (isEmpty()) "" else chunked(2).joinToString(" ")
