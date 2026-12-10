package com.aexdeck.client.data.protocol

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

object FrameCodec {
  const val MAX_FRAME_BYTES = 10 * 1024 * 1024 // 10 MiB

  fun writeFrame(output: OutputStream, payload: ByteArray) {
    val size = payload.size
    if (size > MAX_FRAME_BYTES) {
      throw IOException("Frame size $size exceeds max $MAX_FRAME_BYTES")
    }
    // Coalesce the 4-byte length header and payload into a single write so SSLSocket emits
    // one TLS record / TCP segment instead of 5 separate writes.
    val frame = ByteArray(4 + size)
    frame[0] = ((size ushr 24) and 0xFF).toByte()
    frame[1] = ((size ushr 16) and 0xFF).toByte()
    frame[2] = ((size ushr 8) and 0xFF).toByte()
    frame[3] = (size and 0xFF).toByte()
    System.arraycopy(payload, 0, frame, 4, size)
    output.write(frame)
    output.flush()
  }

  fun readFrame(input: InputStream): ByteArray {
    val dis = DataInputStream(input)
    val length = dis.readInt()
    if (length <= 0 || length > MAX_FRAME_BYTES) {
      throw IOException("Invalid frame length: $length")
    }
    val buffer = ByteArray(length)
    dis.readFully(buffer)
    return buffer
  }
}
