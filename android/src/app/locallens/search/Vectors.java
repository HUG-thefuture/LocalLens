package app.locallens.search;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

final class Vectors {
    private Vectors() {}

    // Version this prefix whenever either the image encoder or preprocessing changes.
    static final class PixelKeys {
        private final ByteBuffer pixels;
        private final MessageDigest digest;

        PixelKeys(int count) {
            pixels = ByteBuffer.allocate(count * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        }

        String encode(int[] rgba) {
            if (rgba.length * Integer.BYTES != pixels.capacity())
                throw new IllegalArgumentException("画面大小不匹配");
            pixels.asIntBuffer().put(rgba);
            return "clip224-v1-" + Base64.getEncoder().withoutPadding()
                    .encodeToString(digest.digest(pixels.array()));
        }
    }

    static float[] unpack(byte[] raw) {
        if (raw.length != 512 * Float.BYTES) return null;
        float[] embedding = new float[512];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(embedding);
        return embedding;
    }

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
