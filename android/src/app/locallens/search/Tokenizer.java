package app.locallens.search;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Basic tokenizer + greedy WordPiece for the bundled Chinese BERT vocabulary. */
final class Tokenizer {
    private static final int MAX_TOKENS = 52;
    private final Map<String, Integer> vocab = new HashMap<>();

    Tokenizer(InputStream file) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file, StandardCharsets.UTF_8))) {
            int id = 0;
            for (String line; (line = reader.readLine()) != null;) vocab.put(line, id++);
        }
        for (String marker : new String[]{"[CLS]", "[UNK]", "[SEP]"}) {
            if (!vocab.containsKey(marker)) throw new IOException("词表不完整");
        }
    }

    long[] encode(String text) {
        List<Integer> ids = new ArrayList<>();
        ids.add(vocab.get("[CLS]"));
        String basic = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < basic.length() && ids.size() < MAX_TOKENS - 1;) {
            int cp = basic.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                appendWord(ids, word);
            } else if (cp == 0xfffd || Character.isISOControl(cp)
                    || Character.getType(cp) == Character.NON_SPACING_MARK
                    || Character.getType(cp) == Character.FORMAT) {
                continue;
            } else if (Character.isIdeographic(cp) || punctuation(cp)) {
                appendWord(ids, word);
                ids.add(vocab.getOrDefault(new String(Character.toChars(cp)), vocab.get("[UNK]")));
            } else {
                word.appendCodePoint(cp);
            }
        }
        appendWord(ids, word);
        int length = Math.min(MAX_TOKENS, ids.size() + 1);
        long[] result = new long[length];
        for (int i = 0; i < length - 1; i++) result[i] = ids.get(i);
        result[length - 1] = vocab.get("[SEP]");
        return result;
    }

    private static boolean punctuation(int cp) {
        if (cp >= 33 && cp <= 47 || cp >= 58 && cp <= 64
                || cp >= 91 && cp <= 96 || cp >= 123 && cp <= 126) return true;
        int type = Character.getType(cp);
        return (type >= Character.DASH_PUNCTUATION && type <= Character.OTHER_PUNCTUATION)
                || type == Character.INITIAL_QUOTE_PUNCTUATION
                || type == Character.FINAL_QUOTE_PUNCTUATION;
    }

    private void appendWord(List<Integer> ids, StringBuilder word) {
        if (word.length() == 0) return;
        int before = ids.size();
        int start = 0;
        while (start < word.length()) {
            Integer token = null;
            int end = word.length();
            while (end > start && word.length() <= 100) {
                token = vocab.get((start == 0 ? "" : "##") + word.substring(start, end));
                if (token != null) break;
                end -= Character.charCount(word.codePointBefore(end));
            }
            if (token == null) {
                ids.subList(before, ids.size()).clear();
                ids.add(vocab.get("[UNK]"));
                break;
            }
            ids.add(token);
            start = end;
        }
        word.setLength(0);
    }
}
