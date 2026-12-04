package bw.harness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reader for PopCap's .pak container as shipped by Bookworm Adventures Deluxe.
 *
 * <p>Layout: every byte is XOR 0xF7; then magic {@code C0 4A C0 BA} + 5 zero bytes, a directory of
 * {@code u8 nameLen, name, u32 size, 9-byte trailer} records, and finally all file bodies concatenated
 * in directory order.
 */
public final class Pak {
    private Pak() {}

    public static Map<String, byte[]> load(Path pak) throws IOException {
        // A user may point at their own Bookworm game directory instead of main.pak: in that case
        // locate main.pak inside it and also import any loose asset files (images, sounds, ...) so
        // the user's own copy works end to end.
        if (Files.isDirectory(pak)) {
            Path mainPak = findMainPak(pak);
            if (mainPak == null) throw new IOException("no main.pak found in " + pak);
            Map<String, byte[]> out = load(mainPak);
            int[] imported = {0};
            try (java.util.stream.Stream<Path> s = Files.walk(pak)) {
                s.filter(Files::isRegularFile).forEach(f -> {
                    String rel = pak.relativize(f).toString().replace('\\', '/');
                    if (rel.equalsIgnoreCase("main.pak")) return;
                    try {
                        byte[] b = Files.readAllBytes(f);
                        out.put(rel, b);
                        imported[0]++;
                        System.out.println("  imported: " + rel + " (" + b.length + " bytes)");
                    } catch (IOException ignored) { }
                });
            }
            System.out.println("game dir: " + pak + "  main.pak: " + mainPak + "  loose assets imported: " + imported[0]);
            return out;
        }
        return loadBytes(Files.readAllBytes(pak));
    }

    /** the same reader for a pak already in memory (Android reads it through the SAF stream) */
    public static Map<String, byte[]> loadBytes(byte[] raw) {
        byte[] d = new byte[raw.length];
        for (int i = 0; i < raw.length; i++) d[i] = (byte) (raw[i] ^ 0xF7);

        // the directory must stay a list: two entries can share a name, and collapsing them
        // would shift every following body by one file length.
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<Integer> sizes = new java.util.ArrayList<>();
        int p = 9;
        while (p < d.length) {
            int n = d[p] & 0xFF;
            if (n == 0 || n > 120 || p + 1 + n + 13 > d.length) break;
            String name = new String(d, p + 1, n, java.nio.charset.StandardCharsets.ISO_8859_1).replace('\\', '/');
            // the directory is not length-prefixed: stop at the first record that is not a file name,
            // otherwise the file bodies that follow get parsed as entries and every offset shifts.
            if (!isFileName(name)) break;
            p += 1 + n;
            int size = readU32(d, p);
            p += 4 + 9;
            names.add(name);
            sizes.add(size);
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        int off = p;
        for (int i = 0; i < names.size(); i++) {
            int size = sizes.get(i);
            if (off + size > d.length) break;
            byte[] body = new byte[size];
            System.arraycopy(d, off, body, 0, size);
            out.putIfAbsent(names.get(i), body);
            off += size;
        }
        return out;
    }

    private static Path findMainPak(Path dir) throws IOException {
        // prefer a top-level main.pak, then search recursively
        Path top = dir.resolve("main.pak");
        if (Files.isRegularFile(top)) return top;
        top = dir.resolve("MAIN.PAK");
        if (Files.isRegularFile(top)) return top;
        try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equalsIgnoreCase("main.pak"))
                    .findFirst().orElse(null);
        }
    }

    private static boolean isFileName(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E) return false;
        }
        return s.indexOf('.') >= 0 || s.indexOf('/') >= 0;
    }

    private static int readU32(byte[] d, int p) {
        return (d[p] & 0xFF) | (d[p + 1] & 0xFF) << 8 | (d[p + 2] & 0xFF) << 16 | (d[p + 3] & 0xFF) << 24;
    }
}
