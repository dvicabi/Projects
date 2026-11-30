package com.feurstagram.extension;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One selected Reel's bounded comment identity registry. The controller supplies
 * parent identity from a validated request; handles and adapter positions never
 * decide which comment a mutation targets. Records do not retain native objects.
 */
final class ReelCommentIndex {
    static final int MAX_RECORDS = 1000;
    static final int MAX_DISPLAY_UNITS = 4000;

    static final class Record {
        final String id, authorId, author, text, parentId;
        final Boolean liked;
        final Integer likes, replies;
        private final boolean valid;

        Record(String id, String authorId, String author, String text, String parentId,
               Boolean liked, Integer likes, Integer replies) {
            this.id = FeedMuteRules.id(id);
            this.authorId = FeedMuteRules.id(authorId);
            this.author = FeedMuteRules.name(author);
            this.text = displayText(text);
            this.parentId = parentId == null ? null : FeedMuteRules.id(parentId);
            this.liked = liked;
            this.likes = count(likes);
            this.replies = count(replies);
            valid = this.id != null && this.authorId != null && this.author != null
                    && this.text != null && !this.text.trim().isEmpty()
                    && (parentId == null || this.parentId != null)
                    && !Objects.equals(this.id, this.parentId);
        }

        boolean valid() { return valid; }

        private Record withLike(Boolean value, Integer count) {
            return new Record(id, authorId, author, text, parentId, value, count, replies);
        }

        private static Integer count(Integer value) { return value != null && value >= 0 ? value : null; }

        private static String displayText(String value) {
            if (value == null || value.length() <= MAX_DISPLAY_UNITS) return value;
            int end = MAX_DISPLAY_UNITS;
            if (Character.isHighSurrogate(value.charAt(end - 1)) && Character.isLowSurrogate(value.charAt(end))) end--;
            return value.substring(0, end);
        }
    }

    private final Map<String,Record> records = new LinkedHashMap<>();

    synchronized Record get(String id) { return records.get(id); }
    synchronized boolean contains(String id) { return records.containsKey(id); }
    synchronized int size() { return records.size(); }
    synchronized void clear() { records.clear(); }

    /** No eviction: an existing rendered comment must not silently lose its identity proof. */
    synchronized boolean put(Record record) {
        if (record == null || !record.valid()) return false;
        Record previous = records.get(record.id);
        if (previous != null && (!previous.authorId.equals(record.authorId)
                || !Objects.equals(previous.parentId, record.parentId))) return false;
        if (previous == null && records.size() >= MAX_RECORDS) return false;
        records.put(record.id, record);
        return true;
    }

    /** Acknowledgement establishes the requested state, not an invented count delta. */
    synchronized boolean confirmLike(String id, boolean liked) {
        Record previous = records.get(id);
        if (previous == null) return false;
        Integer count = previous.likes;
        if (previous.liked == null) count = null;
        else if (previous.liked != liked && count != null)
            count = liked ? (int)Math.min((long)count + 1, Integer.MAX_VALUE) : Math.max(0, count - 1);
        records.put(id, previous.withLike(liked, count));
        return true;
    }

    /** A late/failed mutation cannot be represented as a known like state. */
    synchronized boolean uncertainLike(String id) {
        Record previous = records.get(id);
        if (previous == null) return false;
        records.put(id, previous.withLike(null, null));
        return true;
    }
}
