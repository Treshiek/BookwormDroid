package bw.engine;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Small host-side dictionary used by {@link Widget}'s {@code ValidateWord} /
 * {@code CheckIfWordStillValid} host methods. Loaded once from the bundled
 * {@code words.txt} resource (one word per line).
 */
public final class Dictionary {
    private static final Set<String> WORDS = new HashSet<>();

    static {
        boolean loaded = false;
        // 1) classpath resource shipped in out/
        InputStream in = Dictionary.class.getResourceAsStream("/words.txt");
        if (in == null) in = Dictionary.class.getResourceAsStream("words.txt");
        // 2) filesystem fallback
        if (in == null) {
            try { in = new java.io.FileInputStream("words.txt"); } catch (Exception ignored) {}
        }
        if (in != null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim().toLowerCase();
                    if (!line.isEmpty() && line.matches("[a-z]+")) WORDS.add(line);
                }
                loaded = true;
            } catch (Exception ignored) {}
        }
        if (WORDS.isEmpty()) {
            // minimal fallback so validation still rejects gibberish
            for (String w : new String[]{"the","and","for","are","but","not","you","all","can","fire","key","buy","oak","hum","emu","coy","com"}) WORDS.add(w);
        }
        System.out.println("[dict] loaded " + WORDS.size() + " words" + (loaded ? "" : " (fallback)"));
    }

    private Dictionary() {}

    public static boolean isValid(String word) {
        if (word == null) return false;
        word = word.trim().toLowerCase();
        if (word.length() < 3) return false;
        return WORDS.contains(word);
    }
}
