package com.feurstagram.extension;

/** A one-use, owner/session/media-bound route. No credentials or process-restorable authority. */
final class ReelRoutePermit {
    static final int DIRECT = 1, REPORT = 2;
    static final long LAUNCH_TTL_NANOS = 8_000_000_000L;
    final int route;
    final Object session, media;
    final String owner, selected, canonical;
    private final long issued;
    private boolean consumed, closed;

    private ReelRoutePermit(int route, Object session, Object media, String owner,
                            String selected, String canonical, long issued) {
        this.route=route; this.session=session; this.media=media; this.owner=owner;
        this.selected=selected; this.canonical=canonical; this.issued=issued;
    }

    static ReelRoutePermit create(int route, Object session, Object media, String owner,
                                  String selected, String canonical, long now) {
        if ((route!=DIRECT && route!=REPORT) || session==null || media==null
                || FeedMuteRules.id(owner)==null || !FeedPostKey.valid(canonical)
                || !SharedReelRequestGate.sameMediaId(selected,canonical)) return null;
        return new ReelRoutePermit(route,session,media,owner,selected,canonical,now);
    }

    boolean identity(Object currentSession, Object currentMedia, String currentOwner, String currentCanonical) {
        return !closed && session==currentSession && media==currentMedia
                && owner.equals(currentOwner) && canonical.equals(currentCanonical);
    }

    boolean pending(long now) {
        long elapsed=now-issued;
        return !closed && !consumed && elapsed>=0 && elapsed<LAUNCH_TTL_NANOS;
    }

    boolean consume(Object currentSession, Object currentMedia, String currentOwner,
                    String currentCanonical, long now) {
        if (!pending(now) || !identity(currentSession,currentMedia,currentOwner,currentCanonical)) return false;
        consumed=true;
        return true;
    }

    boolean active() { return consumed && !closed; }
    void close() { closed=true; }
}
