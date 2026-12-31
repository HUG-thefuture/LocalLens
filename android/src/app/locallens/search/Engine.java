package app.locallens.search;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Confined to the indexing/search executor. Only one model is resident at a time. */
final class Engine {
    static final int SIZE = 224;
    private static final int PLANE = SIZE * SIZE;
    private final AssetManager assets;
    private final String apk;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private OrtSession current;
    private String model;
    private Tokenizer tokenizer;
    private VisionInput input;
    private int reused;

    Engine(Context context) {
        assets = context.getAssets();
        apk = context.getApplicationInfo().sourceDir;
    }

    private OrtSession session(String name) throws IOException, OrtException {
        if (current != null && name.equals(model)) return current;
        release();
        // The ONNX importer parses the protobuf before returning. No ORT-format
        // direct weight references are enabled, so the staging buffer can be freed.
        try (PackedModel packed = new PackedModel(apk, name);
             OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            int cores = Runtime.getRuntime().availableProcessors();
            options.setIntraOpNumThreads(Math.max(1, Math.min(4, cores / 2)));
            options.setInterOpNumThreads(1);
            options.setCPUArenaAllocator(true);
            current = env.createSession(packed.data, options);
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

    private static final class VisionInput {
        final Vectors.PixelKeys keys = new Vectors.PixelKeys(PLANE);
        final int[] rgb = new int[PLANE];
        final float[] data = new float[3 * PLANE];
        final FloatBuffer tensor = ByteBuffer.allocateDirect(3 * PLANE * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        final float[] red = new float[256], green = new float[256], blue = new float[256];

        VisionInput() {
            for (int i = 0; i < 256; i++) {
                red[i] = (i / 255f - 0.48145466f) / 0.26862954f;
                green[i] = (i / 255f - 0.4578275f) / 0.26130258f;
                blue[i] = (i / 255f - 0.40821073f) / 0.27577711f;
            }
        }

        void load(Bitmap source) {
            Bitmap scaled = Bitmap.createScaledBitmap(source, SIZE, SIZE, true);
            try {
                scaled.getPixels(rgb, 0, SIZE, 0, 0, SIZE, SIZE);
            } finally {
                if (scaled != source) scaled.recycle();
            }
        }

        void normalize() {
            for (int i = 0; i < PLANE; i++) {
                int p = rgb[i];
                data[i] = red[Color.red(p)];
                data[i + PLANE] = green[Color.green(p)];
                data[i + 2 * PLANE] = blue[Color.blue(p)];
            }
            tensor.clear();
            tensor.put(data);
            tensor.flip();
        }
    }

    float[] image(Bitmap source) throws IOException, OrtException {
        // Image queries are transient and must not extend the user's index.
        if (input == null) input = new VisionInput();
        input.load(source);
        try { return runVision(); }
        finally { input = null; }
    }

    int reused() { return reused; }

    void indexFrame(Bitmap source, long ms, List<Library.Frame> frames, Library db)
            throws IOException, OrtException {
        if (input == null) input = new VisionInput();
        input.load(source);
        String key = input.keys.encode(input.rgb);
        float[] result = null;
        for (Library.Frame f : frames) {
            if (key.equals(f.key)) {
                result = f.embedding;
                break;
            }
        }
        if (result == null) result = db.findEmbedding(key);
        if (result == null) result = runVision();
        else reused++;
        // A repeated frame still needs its own timestamp for exact tie behavior.
        frames.add(new Library.Frame(ms, result, key));
    }

    private float[] runVision() throws IOException, OrtException {
        OrtSession session = session("vision.onnx");
        input.normalize();
        try (OnnxTensor pixels = OnnxTensor.createTensor(env, input.tensor,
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
