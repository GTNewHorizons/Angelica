package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.api.font.FontEffectStyle;
import com.gtnewhorizons.angelica.api.font.FontEffects;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

public class FontEffectParser {

    private FontEffectParser() {}

    public static final String OPEN = "\u2063[angelica:";
    public static final String CLOSE = "\u2063[/angelica]\u2063";
    public static final String END = "]\u2063";

    public static boolean containsMarkers(String text) {
        return text != null && (text.indexOf('\u2063') >= 0 || text.contains(FontEffectFormat.INLINE_OPEN)
            || text.contains(FontEffectFormat.AMP_INLINE_OPEN));
    }

    public static boolean containsMarkers(CharSequence text, int start, int end) {
        if (text instanceof String value && start == 0 && end == value.length()) return containsMarkers(value);
        for (int i = start; i < end; i++) {
            char character = text.charAt(i);
            if (character == '\u2063'
                || (character == '\u00a7' || character == '&') && i + 1 < end && text.charAt(i + 1) == '{') return true;
        }
        return false;
    }

    public static Parsed parse(String text) {
        if (text == null || text.isEmpty()) return new Parsed("", List.of());
        if (!containsMarkers(text)) return new Parsed(text, List.of(new Run(text, null)));
        List<Run> runs = new ObjectArrayList<>();
        StringBuilder plain = new StringBuilder(text.length());
        StringBuilder run = new StringBuilder();
        Cursor cursor = new Cursor(text);
        FontEffectStyle style = null;
        for (Token token; (token = cursor.next()) != null;) {
            if (!Objects.equals(style, token.style())) flush(runs, run, style);
            style = token.style();
            run.append(token.text());
            plain.append(token.text());
        }
        flush(runs, run, style);
        return new Parsed(plain.toString(), List.copyOf(runs));
    }

    private static void flush(List<Run> runs, StringBuilder text, FontEffectStyle style) {
        if (text.length() == 0) return;
        runs.add(new Run(text.toString(), style));
        text.setLength(0);
    }

    private static int headerEnd(String text, int start, String terminator) {
        int limit = Math.min(text.length() - terminator.length(), start + FontEffectFormat.MAX_HEADER_LENGTH);
        for (int i = start; i <= limit; i++) {
            if (text.startsWith(terminator, i)) return i;
        }
        return -1;
    }

    public static class Cursor {

        private final String source;
        private final UnaryOperator<String> preprocessor;
        private final boolean hexResetsStyles;
        private final Predicate<String> rendererAvailable;
        private final ObjectArrayList<Scope> scopes = new ObjectArrayList<>();
        private FontEffectStyle style;
        private String formatting = "";
        private int position;

        public Cursor(String source) {
            this(source, UnaryOperator.identity(), false);
        }

        public Cursor(String source, UnaryOperator<String> preprocessor, boolean hexResetsStyles) {
            this(source, preprocessor, hexResetsStyles, identifier -> true);
        }

        public Cursor(String source, UnaryOperator<String> preprocessor, boolean hexResetsStyles,
            Predicate<String> rendererAvailable) {
            this.source = Objects.requireNonNull(source, "source");
            this.preprocessor = Objects.requireNonNull(preprocessor, "preprocessor");
            this.hexResetsStyles = hexResetsStyles;
            this.rendererAvailable = Objects.requireNonNull(rendererAvailable, "rendererAvailable");
        }

        public Token next() {
            while (position < source.length()) {
                int start = position;
                if (source.startsWith("\u2063\u2063", start)) {
                    position += 2;
                    return new Token("\u2063", style, formatting, start, position, false);
                }
                if (source.startsWith(CLOSE, start)) {
                    if (!scopes.isEmpty()) style = scopes.pop().saved();
                    position += CLOSE.length();
                    continue;
                }
                boolean scoped = source.startsWith(OPEN, start);
                boolean inline = source.startsWith(FontEffectFormat.INLINE_OPEN, start)
                    || AngelicaConfig.enableAmpersandConversion && source.startsWith(FontEffectFormat.AMP_INLINE_OPEN, start);
                if (scoped || inline) {
                    String prefix = scoped ? OPEN : FontEffectFormat.INLINE_OPEN;
                    String terminator = scoped ? END : "}";
                    int end = headerEnd(source, start + prefix.length(), terminator);
                    String header = end < 0 ? "" : source.substring(start + prefix.length(), end);
                    float pause = inline && end >= 0 ? FontEffectFormat.readPause(header) : -1;
                    if (pause >= 0) {
                        position = end + terminator.length();
                        return new Token("", style, formatting, start, position, false, pause);
                    }
                    if (inline && end >= 0 && readStack(header)) {
                        position = end + terminator.length();
                        continue;
                    }
                    FontEffectStyle declared = end < 0 ? null
                        : scoped ? readStyle(header) : FontEffectFormat.readInline(header);
                    if (declared != null && (!inline || rendererAvailable.test(declared.rendererId()))) {
                        if (scoped) scopes.push(new Scope(style, declared));
                        style = declared;
                        position = end + terminator.length();
                        continue;
                    }
                }
                if (inline && source.charAt(start) == '§') {
                    // Keep incomplete declarations visible in an editor. A raw § would eat the next glyph.
                    position++;
                    return new Token("&", style, formatting, start, position, false);
                }
                int length = FontEffectFormat.nativeLength(source, start);
                String value;
                if (length > 0) {
                    position += length;
                    value = source.substring(start, position);
                } else {
                    int candidateLength = preprocessorCandidateLength(start);
                    String original = source.substring(start, start + candidateLength);
                    value = AngelicaConfig.enableAmpersandConversion ? FontEffectFormat.normalizeAmpersand(original) : original;
                    if (AngelicaConfig.enableAmpersandConversion && value.equals(original) && candidateLength == 2 && original.charAt(0) == '&'
                        && FormatCodes.isEnabled(original.charAt(1))) value = "§" + original.charAt(1);
                    if (value.equals(original) && candidateLength > 1) value = preprocessor.apply(original);
                    if (value.equals(original)) {
                        candidateLength = Character.charCount(source.codePointAt(start));
                        value = source.substring(start, start + candidateLength);
                    }
                    position += candidateLength;
                    length = FontEffectFormat.nativeLength(value, 0);
                }
                boolean nativeCode = length > 0 && length == value.length();
                if (nativeCode && FormatCodes.isEnabled(value.charAt(1))) {
                    style = FontEffectFormat.applyColor(style, value);
                    formatting = FontEffectFormat.applyFormatting(formatting, value, hexResetsStyles);
                }
                return new Token(value, style, formatting, start, position, nativeCode);
            }
            return null;
        }

        /**
         * Restores the current native formatting and all open effect scopes after a source split.
         */
        public String continuation() {
            StringBuilder result = new StringBuilder("\u00a7r").append(formatting);
            Iterator<Scope> iterator = scopes.iterator();
            Scope scope = iterator.hasNext() ? iterator.next() : null;
            FontEffectStyle root = scope == null ? style : scope.saved();
            if (root != null) result.append(FontEffects.format(root));
            while (scope != null) {
                Scope next = iterator.hasNext() ? iterator.next() : null;
                FontEffectStyle active = next == null ? style : next.saved();
                result.append(FontEffects.opening(active == null ? scope.opened() : active));
                if (active == null) result.append("\u00a7r").append(formatting);
                scope = next;
            }
            return result.toString();
        }

        // Keep native codes in the stream so the same reset, shadow and positional rules apply
        // to a named wave or rainbow as to its single-letter spelling.
        private boolean readStack(String header) {
            int separator = header.indexOf(';');
            String names = separator < 0 ? header : header.substring(0, separator);
            if (names.indexOf('+') < 0) {
                var entry = FontEffectRegistry.find(names.trim());
                if (entry == null || entry.code() == 0) return false;
            }
            String first = null;
            StringBuilder ids = new StringBuilder();
            StringBuilder codes = new StringBuilder();
            StringBuilder letters = new StringBuilder();
            for (String name : names.split("[+]", -1)) {
                var entry = FontEffectRegistry.find(name.trim());
                if (entry == null) return false;
                if (first == null) first = entry.id();
                if (entry.code() != 0) {
                    if (FormatCodes.isEnabled(entry.code())) {
                        // Color codes clear letter callbacks, so activate the letters after the color.
                        if (entry.glyph() != null) letters.append(entry.prefix());
                        else codes.append(entry.prefix());
                    }
                } else {
                    if (ids.length() > 0) ids.append('+');
                    ids.append(entry.id());
                }
            }
            FontEffectStyle next = style;
            if (ids.length() > 0) {
                if (separator >= 0) ids.append(header, separator, header.length());
                next = FontEffectFormat.readInline(ids.toString());
                if (next == null) return false;
            } else if (separator >= 0) {
                next = FontEffectFormat.readInline(first + header.substring(separator));
                if (next == null) return false;
            }
            style = next;
            String value = codes.append(letters).toString();
            for (int i = 0; i < value.length();) {
                int size = FontEffectFormat.nativeLength(value, i);
                formatting = FontEffectFormat.applyFormatting(formatting, value.substring(i, i + size), hexResetsStyles);
                i += size;
            }
            return true;
        }

        private int preprocessorCandidateLength(int start) {
            char character = source.charAt(start);
            if (character == '\\' && start + 1 < source.length() && source.charAt(start + 1) == '&') return 2;
            if (character != '&' || start + 1 >= source.length()) return Character.charCount(source.codePointAt(start));
            char code = Character.toLowerCase(source.charAt(start + 1));
            if (code == 'g' && ampHex(start + 2) && ampHex(start + 10)) return 18;
            if (code == 'u' && ampHex(start + 2)) return 10;
            if (ampHex(start)) return 8;
            if (code == 'x' && ampHexPairs(start)) return 14;
            return 2;
        }

        private boolean ampHexPairs(int start) {
            if (start + 14 > source.length()) return false;
            for (int i = start + 2; i < start + 14; i += 2) {
                if (source.charAt(i) != '&' || Character.digit(source.charAt(i + 1), 16) < 0) return false;
            }
            return true;
        }

        private boolean ampHex(int start) {
            if (start + 8 > source.length() || source.charAt(start) != '&' || source.charAt(start + 1) != '#')
                return false;
            for (int i = start + 2; i < start + 8; i++) {
                if (Character.digit(source.charAt(i), 16) < 0) return false;
            }
            return true;
        }
    }

    private record Scope(FontEffectStyle saved, FontEffectStyle opened) {}

    public record Token(String text, FontEffectStyle style, String formatting, int start, int end,
        boolean formattingCode, float pause) {

        public Token(String text, FontEffectStyle style, String formatting, int start, int end,
            boolean formattingCode) {
            this(text, style, formatting, start, end, formattingCode, 0);
        }
    }

    private static FontEffectStyle readStyle(String header) {
        String[] fields = header.split(";", -1);
        if (fields.length < 3 || fields.length > 8) return null;
        try {
            IntArrayList colors = new IntArrayList();
            if (!fields[2].isEmpty()) {
                String[] values = fields[2].split(",", -1);
                if (values.length > 8) return null;
                for (String value : values) {
                    if (value.isEmpty() || value.length() > 6) return null;
                    colors.add(Integer.parseInt(value, 16));
                }
            }
            float typing = fields.length >= 4 ? Float.parseFloat(fields[3]) : 0;
            FontEffectStyle style = new FontEffectStyle(FontEffectFormat.qualify(fields[0]), colors, Float.parseFloat(fields[1])).withTyping(typing);
            if (fields.length >= 5 && !fields[4].isEmpty()) style = FontEffectFormat.readEntrance(style, fields[4]);
            if (fields.length >= 6 && !fields[5].isEmpty()) style = FontEffectFormat.readRoll(style, fields[5]);
            if (fields.length >= 7 && !fields[6].isEmpty()) style = FontEffectFormat.readShake(style, fields[6]);
            if (fields.length == 8 && !fields[7].isEmpty()) style = FontEffectFormat.readOptions(style, fields[7]);
            return style;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public record Run(String text, FontEffectStyle style) {}

    public record Parsed(String plainText, List<Run> runs) {}
}
