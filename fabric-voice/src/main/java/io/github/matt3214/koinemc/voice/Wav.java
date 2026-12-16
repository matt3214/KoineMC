package io.github.matt3214.koinemc.voice;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 16 kHz mono 16-bit PCM WAV encoding. */
public final class Wav {
    private Wav() {}

    public static byte[] encode(float[] samples) {
        int dataLen = samples.length * 2;
        ByteBuffer b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + dataLen).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
            .putInt(Microphone.RATE).putInt(Microphone.RATE * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes()).putInt(dataLen);
        for (float s : samples) {
            float v = Math.max(-1f, Math.min(1f, s));
            b.putShort((short) Math.round(v * 32767));
        }
        return b.array();
    }
}
