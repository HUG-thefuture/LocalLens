package app.locallens.search;

import android.os.SharedMemory;
import android.system.ErrnoException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Four independent DEFLATE streams write disjoint slices of a single native buffer.
 * No weight file is created on disk. Keep the mapping only for ONNX protobuf import. */
final class PackedModel implements AutoCloseable {
    private static final int PARTS = 4;
    final ByteBuffer data;

    PackedModel(String apk, String name) throws IOException {
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry[] entries = new ZipEntry[PARTS];
            long size = 0;
            for (int i = 0; i < PARTS; i++) {
                ZipEntry entry = zip.getEntry("assets/" + name + "." + i);
                if (entry == null || entry.getSize() <= 0 || entry.getSize() > Integer.MAX_VALUE - size)
                    throw new IOException("模型文件无效");
                entries[i] = entry;
                size += entry.getSize();
            }
            try (SharedMemory memory = SharedMemory.create("LocalLens " + name, (int) size)) {
                data = memory.mapReadWrite();
                try {
                    load(zip, entries);
                } catch (IOException | RuntimeException | Error failure) {
                    close();
                    throw failure;
                }
            } catch (ErrnoException e) {
                throw new IOException("无法分配模型内存", e);
            }
        }
    }

    private void load(ZipFile zip, ZipEntry[] entries) throws IOException {
        int threads = Math.min(PARTS, Runtime.getRuntime().availableProcessors());
        ExecutorService workers = Executors.newFixedThreadPool(threads);
        Future<?>[] jobs = new Future<?>[PARTS];
        try {
            int offset = 0;
            for (int i = 0; i < PARTS; i++) {
                ZipEntry entry = entries[i];
                ByteBuffer region = data.duplicate();
                region.position(offset);
                offset += (int) entry.getSize();
                region.limit(offset);
                jobs[i] = workers.submit(() -> {
                    try (InputStream source = zip.getInputStream(entry)) {
                        inflate(source, region);
                    }
                    return null;
                });
            }
            for (Future<?> job : jobs) job.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            throw new IOException("模型解压失败", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("模型加载中断", e);
        } finally {
            // Always join writers before unmapping, even when one part failed.
            workers.shutdown();
            boolean interrupted = false;
            while (!workers.isTerminated()) {
                try { workers.awaitTermination(1, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    static void inflate(InputStream source, ByteBuffer target) throws IOException {
        byte[] chunk = new byte[128 * 1024];
        int n;
        while ((n = source.read(chunk)) != -1) {
            if (n > target.remaining()) throw new IOException("模型大小不符");
            target.put(chunk, 0, n);
        }
        if (target.hasRemaining()) throw new IOException("模型不完整");
    }

    @Override public void close() { SharedMemory.unmap(data); }
}
