package com.feurstagram.extension;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Versioned, bounded local portability for the two explicit content-choice maps.
 * No session, credentials, content, viewed history or policy flags enter this format.
 * The owner ID and followed IDs/handles are personal data: the export UI discloses them.
 */
final class ContentPreferencesBackup {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int MAX_RULES_PER_CHANNEL = 10000;
    private static final String FORMAT = "cabessa-content-preferences";
    private ContentPreferencesBackup() {}

    static final class Document {
        final String owner;
        final Map<String,String> feed, stories;
        private Document(String owner, Map<String,String> feed, Map<String,String> stories) {
            if (!canonicalId(owner) || !validMap(feed) || !validMap(stories))
                throw new IllegalArgumentException("Invalid content preferences backup");
            this.owner = owner;
            this.feed = Collections.unmodifiableMap(new TreeMap<>(feed));
            this.stories = Collections.unmodifiableMap(new TreeMap<>(stories));
        }
        int bothCount() {
            int result = 0;
            for (String id : feed.keySet()) if (stories.containsKey(id)) result++;
            return result;
        }
        int accountCount() { return feed.size() + stories.size() - bothCount(); }
    }

    static final class Preview {
        final ScopedContentMutes.Snapshot before;
        final Document after;
        final int feedAdded, feedRemoved, feedRenamed;
        final int storyAdded, storyRemoved, storyRenamed;
        private Preview(ScopedContentMutes.Snapshot before, Document after) {
            this.before = before;
            this.after = after;
            feedAdded = added(before.feed, after.feed);
            feedRemoved = added(after.feed, before.feed);
            feedRenamed = renamed(before.feed, after.feed);
            storyAdded = added(before.stories, after.stories);
            storyRemoved = added(after.stories, before.stories);
            storyRenamed = renamed(before.stories, after.stories);
        }
        boolean changed() {
            return feedAdded + feedRemoved + feedRenamed + storyAdded + storyRemoved + storyRenamed > 0;
        }
    }

    /** Deterministic UTF-8 JSON. This method never writes preferences. */
    static byte[] export(String owner, ScopedContentMutes.Snapshot snapshot) {
        if (snapshot == null || !snapshot.valid || !canonicalId(owner) || !owner.equals(snapshot.owner))
            throw new IllegalArgumentException("Content preferences are unavailable");
        Document data = new Document(owner, snapshot.feed, snapshot.stories);
        StringBuilder text = new StringBuilder(128 + (data.feed.size() + data.stories.size()) * 64);
        text.append("{\"format\":\"").append(FORMAT).append("\",\"version\":1,\"owner\":\"")
                .append(data.owner).append("\",\"feed\":");
        appendRules(text, data.feed);
        text.append(",\"stories\":");
        appendRules(text, data.stories);
        text.append("}\n");
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Content backup exceeds its size limit");
        return bytes;
    }

    /** The input is bounded before decoding; malformed UTF-8 is never silently replaced. */
    static Document parse(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) throw invalid();
        final String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ignored) { throw invalid(); }
        return new Parser(text).document();
    }

    /** Does not own/close the provider stream; the caller uses try-with-resources. */
    static Document read(InputStream input) throws IOException {
        if (input == null) throw invalid();
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        byte[] buffer = new byte[4096];
        int total = 0;
        for (;;) {
            int count = input.read(buffer, 0, Math.min(buffer.length, MAX_BYTES + 1 - total));
            if (count < 0) break;
            if (count == 0) {
                int value = input.read();
                if (value < 0) break;
                out.write(value);
                total++;
            } else {
                total += count;
                if (total > MAX_BYTES) throw invalid();
                out.write(buffer, 0, count);
            }
            if (total > MAX_BYTES) throw invalid();
        }
        return parse(out.toByteArray());
    }

    /** A different account or invalid baseline never yields an actionable preview. */
    static Preview preview(String currentOwner, ScopedContentMutes.Snapshot expected, Document incoming) {
        if (!canonicalId(currentOwner) || expected == null || !expected.valid || incoming == null
                || !currentOwner.equals(expected.owner) || !currentOwner.equals(incoming.owner))
            throw new IllegalArgumentException("Backup does not match the current account");
        return new Preview(expected, incoming);
    }

    /** Caller must also recheck exact native session identity immediately before applying. */
    static ScopedContentMutes.ReplaceResult apply(Context context, String currentOwner, Preview preview) {
        if (preview == null || !canonicalId(currentOwner) || !currentOwner.equals(preview.after.owner)
                || !currentOwner.equals(preview.before.owner)) return ScopedContentMutes.ReplaceResult.INVALID;
        return ScopedContentMutes.replace(context, currentOwner, preview.before,
                preview.after.feed, preview.after.stories);
    }

    private static int added(Map<String,String> before, Map<String,String> after) {
        int result = 0;
        for (String id : after.keySet()) if (!before.containsKey(id)) result++;
        return result;
    }
    private static int renamed(Map<String,String> before, Map<String,String> after) {
        int result = 0;
        for (Map.Entry<String,String> entry : after.entrySet()) {
            String previous = before.get(entry.getKey());
            if (previous != null && !previous.equals(entry.getValue())) result++;
        }
        return result;
    }
    private static boolean canonicalId(String id) {
        return id != null && id.matches("0|[1-9][0-9]{0,29}");
    }
    private static boolean canonicalName(String name) {
        return name != null && name.matches("[a-z0-9._]{1,30}");
    }
    private static boolean validMap(Map<String,String> rules) {
        if (rules == null || rules.size() > MAX_RULES_PER_CHANNEL) return false;
        for (Map.Entry<String,String> rule : rules.entrySet())
            if (!canonicalId(rule.getKey()) || !canonicalName(rule.getValue())) return false;
        return true;
    }
    private static void appendRules(StringBuilder out, Map<String,String> rules) {
        out.append('[');
        boolean first = true;
        for (Map.Entry<String,String> rule : rules.entrySet()) {
            if (!first) out.append(',');
            first = false;
            // Canonical IDs and handles cannot contain JSON delimiters/escapes.
            out.append("{\"id\":\"").append(rule.getKey()).append("\",\"name\":\"")
                    .append(rule.getValue()).append("\"}");
        }
        out.append(']');
    }
    private static IOException invalid() { return new IOException("Invalid content preferences backup"); }

    /** Fixed-shape parser: no general objects, recursion, coercion, ignored fields or permissive JSON. */
    private static final class Parser {
        private final String text;
        private int position;
        Parser(String text) { this.text = text; }
        Document document() throws IOException {
            expect('{');
            Set<String> seen = new HashSet<>();
            String owner = null;
            Map<String,String> feed = null, stories = null;
            boolean version = false, format = false;
            if (!consume('}')) {
                do {
                    String key = string(16);
                    if (!seen.add(key)) throw invalid();
                    expect(':');
                    switch (key) {
                        case "format": format = FORMAT.equals(string(32)); if (!format) throw invalid(); break;
                        case "version": expect('1'); version = true; break;
                        case "owner": owner = string(30); if (!canonicalId(owner)) throw invalid(); break;
                        case "feed": feed = rules(); break;
                        case "stories": stories = rules(); break;
                        default: throw invalid();
                    }
                } while (consume(','));
                expect('}');
            }
            whitespace();
            if (position != text.length() || !format || !version || owner == null || feed == null || stories == null)
                throw invalid();
            try { return new Document(owner, feed, stories); }
            catch (IllegalArgumentException ignored) { throw invalid(); }
        }
        private Map<String,String> rules() throws IOException {
            expect('[');
            Map<String,String> result = new TreeMap<>();
            if (consume(']')) return result;
            do {
                if (result.size() >= MAX_RULES_PER_CHANNEL) throw invalid();
                expect('{');
                String id = null, name = null;
                Set<String> seen = new HashSet<>();
                if (!consume('}')) {
                    do {
                        String key = string(8);
                        if (!seen.add(key)) throw invalid();
                        expect(':');
                        if ("id".equals(key)) id = string(30);
                        else if ("name".equals(key)) name = string(30);
                        else throw invalid();
                    } while (consume(','));
                    expect('}');
                }
                if (!canonicalId(id) || !canonicalName(name) || result.put(id, name) != null) throw invalid();
            } while (consume(','));
            expect(']');
            return result;
        }
        private String string(int limit) throws IOException {
            expect('"');
            StringBuilder result = new StringBuilder(Math.min(limit, 32));
            while (position < text.length()) {
                char next = text.charAt(position++);
                if (next == '"') return result.toString();
                if (next < 0x20) throw invalid();
                if (next == '\\') {
                    if (position == text.length()) throw invalid();
                    char escaped = text.charAt(position++);
                    switch (escaped) {
                        case '"': next = '"'; break;
                        case '\\': next = '\\'; break;
                        case '/': next = '/'; break;
                        case 'b': next = '\b'; break;
                        case 'f': next = '\f'; break;
                        case 'n': next = '\n'; break;
                        case 'r': next = '\r'; break;
                        case 't': next = '\t'; break;
                        case 'u':
                            int value = 0;
                            for (int i = 0; i < 4; i++) {
                                if (position == text.length()) throw invalid();
                                char digit = text.charAt(position++);
                                int hex = digit >= '0' && digit <= '9' ? digit - '0'
                                        : digit >= 'a' && digit <= 'f' ? digit - 'a' + 10
                                        : digit >= 'A' && digit <= 'F' ? digit - 'A' + 10 : -1;
                                if (hex < 0) throw invalid();
                                value = value * 16 + hex;
                            }
                            next = (char) value;
                            break;
                        default: throw invalid();
                    }
                }
                if (result.length() >= limit) throw invalid();
                result.append(next);
            }
            throw invalid();
        }
        private void expect(char wanted) throws IOException { if (!consume(wanted)) throw invalid(); }
        private boolean consume(char wanted) {
            whitespace();
            if (position == text.length() || text.charAt(position) != wanted) return false;
            position++;
            return true;
        }
        private void whitespace() {
            while (position < text.length()) {
                char next = text.charAt(position);
                if (next != ' ' && next != '\t' && next != '\r' && next != '\n') return;
                position++;
            }
        }
    }
}
