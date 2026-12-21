package io.github.claniel.optimizer.edit;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A file as lines plus their exact line endings. The bytes are read as
 * ISO-8859-1, which maps every byte to one char and back, so whatever the
 * file's encoding, untouched lines are written back byte for byte.
 */
final class Lines {
    static final String BOM = "\u00EF\u00BB\u00BF";

    final List<String> text = new ArrayList<>();
    final List<String> eol = new ArrayList<>();
    final String bom;

    private Lines(String bom) {
        this.bom = bom;
    }

    static Lines of(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.ISO_8859_1);
        String bom = s.startsWith(BOM) ? BOM : "";
        Lines l = new Lines(bom);
        s = s.substring(bom.length());
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                boolean cr = i > start && s.charAt(i - 1) == '\r';
                l.text.add(s.substring(start, cr ? i - 1 : i));
                l.eol.add(cr ? "\r\n" : "\n");
                start = i + 1;
            }
        }
        if (start < s.length()) {
            l.text.add(s.substring(start));
            l.eol.add("");
        }
        return l;
    }

    byte[] bytes() {
        StringBuilder sb = new StringBuilder(bom);
        for (int i = 0; i < text.size(); i++) {
            sb.append(text.get(i)).append(eol.get(i));
        }
        return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    int size() {
        return text.size();
    }

    String get(int i) {
        return text.get(i);
    }

    void set(int i, String line) {
        text.set(i, line);
    }
}
