package com.ucp.client.data.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

object FrameCodec {
  const val MAX_FRAME_BYTES = 10 * 1024 * 1024 // 10 MiB

  fun writeFrame(output: OutputStream, payload: ByteArray) {
    if (payload.size > MAX_FRAME_BYTES) {
      throw IOException("Frame size ${payload.size} exceeds max $MAX_FRAME_BYTES")
    }
    val dos = DataOutputStream(output)
    dos.writeInt(payload.size)
    dos.write(payload)
    dos.flush()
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
