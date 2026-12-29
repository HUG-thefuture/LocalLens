package app.locallens.search;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Color;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Confined to the indexing/search executor. Only one model is resident at a time. */
final class Engine {
    static final int SIZE = 224;
    private static final int PLANE = SIZE * SIZE;
    private final AssetManager assets;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private OrtSession current;
    private String model;
    private Tokenizer tokenizer;

    Engine(Context context) {
        assets = context.getAssets();
    }

    private OrtSession session(String name) throws IOException, OrtException {
        if (current != null && name.equals(model)) return current;
        release();
        // APK stores the ONNX assets uncompressed. Map the relevant region without copying
        // model weights into a second file or a large Java heap array.
        try (AssetFileDescriptor fd = assets.openFd(name);
             FileInputStream stream = new FileInputStream(fd.getFileDescriptor());
             OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            ByteBuffer buffer = stream.getChannel().map(FileChannel.MapMode.READ_ONLY,
                    fd.getStartOffset(), fd.getDeclaredLength());
            int cores = Runtime.getRuntime().availableProcessors();
            options.setIntraOpNumThreads(Math.max(1, Math.min(4, cores / 2)));
            options.setInterOpNumThreads(1);
            options.setCPUArenaAllocator(false);
            current = env.createSession(buffer, options);
            model = name;
            return current;
        }
    }

    void release() {
        if (current == null) return;
        try {
            current.close();
        } catch (OrtException ignored) {
            // No live references are retained after teardown.
        } finally {
            current = null;
        }
    }

    float[] text(String phrase) throws IOException, OrtException {
        if (tokenizer == null) tokenizer = new Tokenizer(assets.open("vocab.txt"));
        long[] ids = tokenizer.encode(phrase);
        if (ids.length <= 2) throw new IllegalArgumentException("请输入画面描述");
        long[] mask = new long[ids.length];
        Arrays.fill(mask, 1);
        long[] shape = {1, ids.length};
        OrtSession session = session("text.onnx");
        try (OnnxTensor tokens = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape);
             OnnxTensor attention = OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape)) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", tokens);
            inputs.put("attention_mask", attention);
            return predict(session, inputs, "text_embeds");
        }
    }

    float[] image(Bitmap input) throws IOException, OrtException {
        Bitmap scaled = Bitmap.createScaledBitmap(input, SIZE, SIZE, true);
        int[] rgb = new int[PLANE];
        scaled.getPixels(rgb, 0, SIZE, 0, 0, SIZE, SIZE);
        if (scaled != input) scaled.recycle();
        float[] data = new float[3 * PLANE];
        for (int i = 0; i < PLANE; i++) {
            int p = rgb[i];
            data[i] = (Color.red(p) / 255f - 0.48145466f) / 0.26862954f;
            data[i + PLANE] = (Color.green(p) / 255f - 0.4578275f) / 0.26130258f;
            data[i + 2 * PLANE] = (Color.blue(p) / 255f - 0.40821073f) / 0.27577711f;
        }
        OrtSession session = session("vision.onnx");
        try (OnnxTensor pixels = OnnxTensor.createTensor(env, FloatBuffer.wrap(data),
                                                        new long[]{1, 3, SIZE, SIZE})) {
            return predict(session, Collections.singletonMap("pixel_values", pixels), "image_embeds");
        }
    }

    private float[] predict(OrtSession session, Map<String, OnnxTensor> inputs, String name)
            throws OrtException {
        try (OrtSession.Result result = session.run(inputs, Collections.singleton(name))) {
            float[] embedding = ((float[][]) result.get(0).getValue())[0];
            if (embedding.length != 512) throw new IllegalStateException("模型版本不匹配");
            return Vectors.unit(embedding);
        }
    }
}
