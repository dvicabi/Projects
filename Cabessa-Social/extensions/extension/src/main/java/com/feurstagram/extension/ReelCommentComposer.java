package com.feurstagram.extension;

import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * In-memory draft for one selected Reel. A submission owns an immutable copy of
 * its text and reply target. An ambiguous send cannot be retried without a
 * controller-verified reconciliation against the server's idempotence token.
 * The controller separately proves that a reply target belongs to this Reel.
 */
final class ReelCommentComposer {
    // Local input bound, not a claim about every server-side comment restriction.
    static final int MAX_CODE_POINTS = 2200;

    static final class Submission {
        final String text, parentId, clientToken;
        final long compositionMillis;
        final int deletionCount;
        private Submission(String text, String parentId, long compositionMillis, int deletionCount) {
            this.text = text;
            this.parentId = parentId;
            this.clientToken = UUID.randomUUID().toString();
            this.compositionMillis = compositionMillis;
            this.deletionCount = deletionCount;
        }
    }

    private final LongSupplier clock;
    private String text = "", parentId;
    private Submission active, unknown;
    private boolean ambiguous, closed;
    private boolean started;
    private long firstEdit;
    private int deletions;

    ReelCommentComposer() { this(() -> System.nanoTime() / 1_000_000L); }
    ReelCommentComposer(LongSupplier clock) { this.clock = Objects.requireNonNull(clock); }

    synchronized String text() { return text; }
    synchronized String parentId() { return parentId; }
    synchronized boolean busy() { return active != null; }
    synchronized boolean uncertain() { return ambiguous; }
    synchronized Submission uncertainSubmission() { return unknown; }

    /**
     * Keep invalid input visible and retained, but never submit it. Returning an
     * old valid value after rejecting an edit could send text the user no longer
     * sees. False means editing is locked, not that an older draft is sendable.
     */
    synchronized boolean draft(String value, String replyParentId) {
        if (closed || active != null || ambiguous) return false;
        String next = value == null ? "" : value;
        if (!text.equals(next)) {
            if (!started && !next.isEmpty()) { firstEdit = clock.getAsLong(); started = true; }
            if (next.length() < text.length() && deletions < Integer.MAX_VALUE) deletions++;
        }
        text = next;
        parentId = replyParentId;
        return true;
    }

    synchronized boolean replyTo(String replyParentId) { return draft(text, replyParentId); }
    synchronized boolean cancelReply() { return draft(text, null); }

    synchronized boolean canSend() {
        return !closed && active == null && !ambiguous && validText(text)
                && (parentId == null || FeedMuteRules.id(parentId) != null);
    }

    synchronized Submission begin() {
        if (!canSend()) return null;
        long duration = started ? Math.max(0L, clock.getAsLong() - firstEdit) : 0L;
        active = new Submission(text, parentId, duration, deletions);
        return active;
    }

    /** Only a controller-verified server result may call this method. */
    synchronized boolean confirmed(Submission submission) {
        if (submission == null || submission != active || closed) return false;
        active = null;
        if (Objects.equals(text, submission.text) && Objects.equals(parentId, submission.parentId)) {
            text = "";
            parentId = null;
            resetMetrics();
        }
        return true;
    }

    /** Request construction/validation failed before dispatch: safe to edit or try again. */
    synchronized boolean notSent(Submission submission) {
        if (submission == null || submission != active || closed) return false;
        active = null;
        return true;
    }

    /** Dispatch may have reached the server. Preserve the draft without permitting another send. */
    synchronized boolean uncertain(Submission submission) {
        if (submission == null || submission != active || closed) return false;
        active = null;
        unknown = submission;
        ambiguous = true;
        return true;
    }

    /**
     * The controller must first prove a fresh server row matches this exact
     * submission's client token, author, selected media, parent and text. This
     * is not a retry/reset button, and ordinary late callbacks cannot use it.
     */
    synchronized boolean reconciled(Submission submission) {
        if (closed || !ambiguous || submission == null || submission != unknown
                || !Objects.equals(text, submission.text) || !Objects.equals(parentId, submission.parentId)) return false;
        text = "";
        parentId = null;
        unknown = null;
        ambiguous = false;
        resetMetrics();
        return true;
    }

    synchronized void close() {
        if (active != null) { ambiguous = true; unknown = active; }
        active = null;
        closed = true;
        resetMetrics();
    }

    private void resetMetrics() { started = false; firstEdit = 0; deletions = 0; }

    static boolean validText(String value) {
        if (value == null || value.isEmpty()) return false;
        int points = 0;
        boolean visible = false;
        for (int i = 0; i < value.length();) {
            char first = value.charAt(i++);
            final int point;
            if (Character.isHighSurrogate(first)) {
                if (i >= value.length() || !Character.isLowSurrogate(value.charAt(i))) return false;
                point = Character.toCodePoint(first, value.charAt(i++));
            } else {
                if (Character.isLowSurrogate(first)) return false;
                point = first;
            }
            if (++points > MAX_CODE_POINTS) return false;
            if (Character.isISOControl(point) && point != '\n' && point != '\r' && point != '\t') return false;
            if (!Character.isWhitespace(point) && !Character.isSpaceChar(point)
                    && Character.getType(point) != Character.FORMAT) visible = true;
        }
        return visible;
    }
}
