package com.feurstagram.extension;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Account-scoped Story delivery filter. Only direct Story containers are touched:
 * tray/reels_media arrays, reels/cached_reels maps, or a selected reel object. Other response
 * fields, cursors, nested media and surviving entries keep their original bytes.
 * One entry is buffered, up to 1 MiB. With exclusions active, an oversized or
 * malformed entry is omitted rather than leaking a late-appearing hidden owner.
 */
final class StoryMuteFilter {
    private static final int MAX_ITEM = 1024 * 1024;
    private static final int NONE = 0, ARRAY = 1, MAP = 2, SINGLE = 3;
    private final Set<String> hidden;
    private final String target;
    private final boolean denyAll;
    private int depth, mode, itemDepth, mapStage;
    private boolean started, passthrough, quoted, escaped, keyString, wantKey, wantValue;
    private boolean emitted, active, itemQuoted, itemEscaped, scalar, oversized;
    private String field, mapKey;
    private ByteArrayOutputStream key, item, memberPrefix;

    StoryMuteFilter(String owner, String selectedOwner) {
        ScopedContentMutes.Snapshot choices = ScopedContentMutes.snapshot(null, owner);
        hidden = Collections.unmodifiableSet(new HashSet<>(choices.stories.keySet()));
        denyAll = !choices.valid;
        target = selectedOwner;
    }

    synchronized ByteBuffer filter(ByteBuffer source) {
        if (!denyAll && hidden.isEmpty()) return source;
        ByteBuffer input = source.duplicate();
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.remaining());
        while (input.hasRemaining()) accept(input.get() & 255, out);
        return ByteBuffer.wrap(out.toByteArray());
    }

    private static boolean space(int c) { return c == ' ' || c == '\n' || c == '\r' || c == '\t'; }

    private void accept(int c, ByteArrayOutputStream out) {
        if (passthrough) { out.write(c); return; }
        if (!started && !space(c)) {
            started = true;
            if (c != '{') { passthrough = true; out.write(c); return; }
        }
        if (mode != NONE) { acceptContainer(c, out); return; }
        if (quoted) {
            out.write(c);
            if (keyString && key != null) {
                if (key.size() < 256) key.write(c); else key = null;
            }
            if (escaped) escaped = false;
            else if (c == '\\') escaped = true;
            else if (c == '"') {
                quoted = false;
                if (keyString) { field = key == null ? null : FeedAuthor.key(key.toByteArray()); wantKey = false; }
                keyString = false; key = null;
            }
            return;
        }
        if (wantValue && !space(c)) {
            wantValue = false;
            if (depth == 1) {
                if (c == '[' && ("tray".equals(field) || "reels_media".equals(field))) mode = ARRAY;
                else if (c == '{' && ("reels".equals(field) || "cached_reels".equals(field))) mode = MAP;
                else if (c == '{' && "reel".equals(field)) mode = SINGLE;
                if (mode != NONE) {
                    field = null; emitted = false; mapStage = 0; mapKey = null;
                    if (mode == SINGLE) startItem(c, out); else out.write(c);
                    return;
                }
            }
            field = null;
        }
        out.write(c);
        if (c == '"') {
            quoted = true; escaped = false; keyString = depth == 1 && wantKey;
            if (keyString) { key = new ByteArrayOutputStream(32); key.write(c); }
        } else if (c == '{' || c == '[') {
            depth++; if (depth == 1 && c == '{') wantKey = true;
        } else if (c == '}' || c == ']') {
            depth--; if (depth == 0) { wantKey = false; field = null; }
        } else if (c == ':' && depth == 1) wantValue = true;
        else if (c == ',' && depth == 1) { wantKey = true; field = null; }
    }

    private void acceptContainer(int c, ByteArrayOutputStream out) {
        if (active) {
            if (scalar && (space(c) || c == ',' || c == ']' || c == '}')) {
                endItem(out); acceptContainer(c, out); return;
            }
            acceptItem(c, out); return;
        }
        if (mode == MAP) {
            if (mapStage == 0) {
                if (space(c) || c == ',') return;
                if (c == '}') { mode = NONE; out.write(c); return; }
                memberPrefix = new ByteArrayOutputStream(64); key = new ByteArrayOutputStream(32);
                itemEscaped = false; mapStage = 1;
                // An invalid map is left to the native parser, without its content.
                if (c != '"') { passthrough = true; out.write(c); return; }
                memberPrefix.write(c); key.write(c); return;
            }
            if (mapStage == 1) {
                if (memberPrefix.size() < 1024) memberPrefix.write(c);
                if (key != null) { if (key.size() < 256) key.write(c); else key = null; }
                if (itemEscaped) itemEscaped = false;
                else if (c == '\\') itemEscaped = true;
                else if (c == '"') {
                    mapKey = key == null ? null : FeedAuthor.key(key.toByteArray());
                    key = null; mapStage = 2;
                }
                return;
            }
            if (mapStage == 2) {
                if (space(c)) return;
                if (c != ':') { passthrough = true; out.write(c); return; }
                memberPrefix.write(':'); mapStage = 3; return;
            }
            if (space(c)) return;
        } else {
            if (space(c) || c == ',') return;
            if (c == ']') { mode = NONE; out.write(c); return; }
        }
        startItem(c, out);
    }

    private void startItem(int c, ByteArrayOutputStream out) {
        active = true; item = new ByteArrayOutputStream(4096); itemDepth = 0;
        itemQuoted = false; itemEscaped = false; oversized = false;
        scalar = c != '{' && c != '[' && c != '"';
        acceptItem(c, out);
    }

    private void acceptItem(int c, ByteArrayOutputStream out) {
        if (!oversized) {
            if (item.size() < MAX_ITEM) item.write(c);
            else { oversized = true; item = null; }
        }
        if (itemQuoted) {
            if (itemEscaped) itemEscaped = false;
            else if (c == '\\') itemEscaped = true;
            else if (c == '"') { itemQuoted = false; if (itemDepth == 0) endItem(out); }
        } else if (c == '"') itemQuoted = true;
        else if (c == '{' || c == '[') itemDepth++;
        else if (c == '}' || c == ']') { if (--itemDepth == 0) endItem(out); }
    }

    private void endItem(ByteArrayOutputStream out) {
        byte[] bytes = oversized ? null : item.toByteArray();
        boolean drop = denyAll || oversized || (mode == SINGLE && hidden.contains(target))
                || (mode == MAP && (mapKey == null || hidden.contains(mapKey)));
        if (!drop) {
            try { drop = hiddenOwner(bytes); }
            catch (RuntimeException malformed) { drop = true; }
        }
        if (!drop) {
            if (mode != SINGLE) { if (emitted) out.write(','); emitted = true; }
            if (mode == MAP) {
                byte[] prefix = memberPrefix.toByteArray(); out.write(prefix, 0, prefix.length);
            }
            out.write(bytes, 0, bytes.length);
        } else if (mode == SINGLE) {
            out.write('n'); out.write('u'); out.write('l'); out.write('l');
        }
        active = false; item = null; itemQuoted = false; itemEscaped = false; scalar = false;
        itemDepth = 0; mapStage = 0; mapKey = null; memberPrefix = null;
        if (mode == SINGLE) mode = NONE;
    }

    @SuppressWarnings("unchecked")
    private boolean hiddenOwner(byte[] bytes) {
        Reader reader = new Reader(new String(bytes, StandardCharsets.UTF_8));
        Object value = reader.value(0); reader.ws();
        if (reader.p != reader.s.length()) throw new IllegalArgumentException();
        if (!(value instanceof Map)) return false;
        Object user = ((Map<String, Object>) value).get("user");
        if (!(user instanceof Map)) return false;
        Map<String, Object> owner = (Map<String, Object>) user;
        // Check each direct identity alias; captions, mentions and reshares are never owners.
        for (String key : new String[]{"pk", "pk_id", "id"}) {
            Object id = owner.get(key);
            if (id instanceof String && hidden.contains(id)) return true;
        }
        return false;
    }

    /** Bounded strict JSON validation; arrays are validated without retaining their items. */
    private static final class Reader {
        final String s; int p, tokens;
        Reader(String s) { this.s = s; }
        void ws() { while (p < s.length() && " \r\n\t".indexOf(s.charAt(p)) >= 0) p++; }
        char take() { if (p >= s.length()) throw new IllegalArgumentException(); return s.charAt(p++); }
        boolean eat(char c) { ws(); if (p < s.length() && s.charAt(p) == c) { p++; return true; } return false; }
        void need(char c) { if (!eat(c)) throw new IllegalArgumentException(); }
        String quoted() {
            ws(); if (take() != '"') throw new IllegalArgumentException();
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = take(); if (c == '"') return b.toString();
                if (c < 32) throw new IllegalArgumentException();
                if (c == '\\') {
                    c = take();
                    switch (c) {
                        case '"': case '\\': case '/': break;
                        case 'b': c = '\b'; break; case 'f': c = '\f'; break;
                        case 'n': c = '\n'; break; case 'r': c = '\r'; break; case 't': c = '\t'; break;
                        case 'u':
                            int n = 0;
                            for (int i = 0; i < 4; i++) { int d = Character.digit(take(), 16); if (d < 0) throw new IllegalArgumentException(); n = n * 16 + d; }
                            c = (char)n; break;
                        default: throw new IllegalArgumentException();
                    }
                }
                b.append(c);
            }
        }
        Object value(int depth) {
            if (depth > 64 || ++tokens > 100000) throw new IllegalArgumentException();
            ws(); if (p >= s.length()) throw new IllegalArgumentException();
            char c = s.charAt(p);
            if (c == '"') return quoted();
            if (eat('{')) {
                Map<String, Object> result = new HashMap<>();
                if (eat('}')) return result;
                do { String key = quoted(); need(':'); if (result.containsKey(key)) throw new IllegalArgumentException(); result.put(key, value(depth + 1)); } while (eat(','));
                need('}'); return result;
            }
            if (eat('[')) {
                if (!eat(']')) { do { value(depth + 1); } while (eat(',')); need(']'); }
                return null;
            }
            int start = p;
            while (p < s.length() && " ,]}\r\n\t".indexOf(s.charAt(p)) < 0) p++;
            String token = s.substring(start, p);
            if ("true".equals(token) || "false".equals(token) || "null".equals(token)) return null;
            if (!token.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) throw new IllegalArgumentException();
            return token;
        }
    }
}
