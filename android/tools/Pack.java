import java.io.BufferedOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Host-only packaging helper. Preserve aapt2 storage choices, especially for
 * resources.arsc. The FILTERED strategy favors the ONNX weights' byte distribution. */
final class Pack extends ZipOutputStream {
    Pack(OutputStream destination) {
        super(new BufferedOutputStream(destination));
        setLevel(Deflater.BEST_COMPRESSION);
    }

    public static void main(String[] args) throws IOException {
        // Flat ZIP for Chromium uses the same compression but keeps each model whole.
        boolean extension = args[0].equals("--extension");
        try (ZipFile base = extension ? null : new ZipFile(args[0]);
             Pack out = new Pack(Files.newOutputStream(Path.of(args[1])))) {
            var resources = extension ? java.util.Collections.<ZipEntry>emptyEnumeration() : base.entries();
            while (resources.hasMoreElements()) {
                ZipEntry item = resources.nextElement();
                ZipEntry entry = new ZipEntry(item.getName());
                if (item.getMethod() == STORED) {
                    entry.setMethod(STORED);
                    entry.setSize(item.getSize());
                    entry.setCrc(item.getCrc());
                }
                out.putNextEntry(entry);
                try (var input = base.getInputStream(item)) { input.transferTo(out); }
                out.closeEntry();
            }
            for (int i = 2; i < args.length; i += 2) {
                String name = args[i];
                out.def.setStrategy(name.endsWith(".onnx") ? Deflater.FILTERED : Deflater.DEFAULT_STRATEGY);
                Path source = Path.of(args[i + 1]);
                int count = !extension && name.endsWith(".onnx") ? 4 : 1;
                long size = Files.size(source);
                byte[] buf = new byte[128 * 1024];
                try (var input = Files.newInputStream(source)) {
                    for (int part = 0; part < count; ++part) {
                        String suffix = count == 1 ? "" : "." + part;
                        out.putNextEntry(new ZipEntry(name + suffix));
                        long bytes = size * (part + 1) / count - size * part / count;
                        while (bytes > 0) {
                            int n = input.read(buf, 0, (int) Math.min(buf.length, bytes));
                            if (n < 0) throw new IOException("Truncated input: " + name);
                            out.write(buf, 0, n);
                            bytes -= n;
                        }
                        out.closeEntry();
                    }
                }
            }
        }
    }
}
