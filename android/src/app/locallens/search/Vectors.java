package app.locallens.search;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

final class Vectors {
    private Vectors() {}

    static float[] unit(float[] v) {
        double norm = 0;
        for (float value : v) norm += (double) value * value;
        if (!(norm > 0) || !Double.isFinite(norm)) throw new IllegalArgumentException("特征生成失败");
        norm = Math.sqrt(norm);
        for (int i = 0; i < v.length; i++) v[i] = (float) (v[i] / norm);
        return v;
    }

    static byte[] pack(float[] v) {
        ByteBuffer raw = ByteBuffer.allocate(v.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        raw.asFloatBuffer().put(v);
        return raw.array();
    }

    static float similarity(byte[] raw, float[] query) {
        if (query.length * Float.BYTES != raw.length) throw new IllegalStateException("索引版本不匹配");
        FloatBuffer vector = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        float score = 0;
        for (float q : query) score += vector.get() * q;
        return score;
    }
}
