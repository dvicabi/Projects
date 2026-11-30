package com.feurstagram.extension;

import java.net.URI;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Filters successful delivery JSON while preserving native error and authentication bodies. */
public final class ResponseFilter {
    private ResponseFilter() {}

    // One state per request dispatcher; weak keys also release abandoned requests.
    private static final Map<Object, JsonContentFilter> RESPONSES =
            Collections.synchronizedMap(new WeakHashMap<Object, JsonContentFilter>());

    private static final Map<Object, FollowingMuteFilter> FOLLOWING =
            Collections.synchronizedMap(new WeakHashMap<Object, FollowingMuteFilter>());

    private static final Map<Object, StoryMuteFilter> STORIES =
            Collections.synchronizedMap(new WeakHashMap<Object, StoryMuteFilter>());

    // Replaced with direct, version-resolved field reads by the patch.
    static URI requestUri(Object request) { return null; }
    static int responseStatus(Object response) { return 0; }
    static String requestOwner(Object request) { return null; }

    // Snapshot the account attached to the native request, not the screen's later account.
    private static final Map<Object,String> OWNERS = Collections.synchronizedMap(new WeakHashMap<>());
    public static void captureOwner(Object request) {
        if(request==null)return;
        try {
            URI uri=requestUri(request);
            if(!RequestPolicy.isTimeline(uri)&&!RequestPolicy.isStoryDelivery(uri))return;
            String owner=FeedMuteRules.id(requestOwner(request));
            rememberOwner(request,owner);
        } catch(RuntimeException|LinkageError ignored) { rememberOwner(request,null); }
    }
    private static void rememberOwner(Object request,String owner) {
        String value=owner==null?"":owner;
        synchronized(OWNERS){
            // A reused request whose auth identity changes is ambiguous, not the new account.
            String previous=OWNERS.get(request);
            OWNERS.put(request,previous==null||previous.equals(value)?value:"");
        }
    }

    public static void onResponse(Object dispatcher, Object response, Object request) {
        FOLLOWING.remove(dispatcher);
        STORIES.remove(dispatcher);
        String owner = FeedMuteRules.id(OWNERS.remove(request));
        URI uri = requestUri(request);
        int status = responseStatus(response);
        if (status < 200 || status >= 300) {
            RESPONSES.remove(dispatcher);
            return;
        }
        if (Block.hidesResponse(uri)) {
            String path = RequestPolicy.path(uri);
            RESPONSES.put(dispatcher, new JsonContentFilter(RequestPolicy.family(path, "/ads/graphql/")));
        } else {
            RESPONSES.remove(dispatcher);
            // Account-scoped policies apply only to exact content delivery
            // families. DMs, login, uploads and native error bodies stay native.
            // A missing/changed captured owner has no confirmed exclusion policy.
            // The timeline filter withholds recognized posts while preserving
            // unrelated rows and native continuation metadata in that case.
            if (RequestPolicy.isTimeline(uri)) FOLLOWING.put(dispatcher, new FollowingMuteFilter(owner));
            else if (RequestPolicy.isStoryDelivery(uri) && owner != null)
                STORIES.put(dispatcher, new StoryMuteFilter(owner, RequestPolicy.storyTarget(uri)));
        }
    }

    public static ByteBuffer onBody(Object dispatcher, Object request, ByteBuffer body) {
        JsonContentFilter filter = RESPONSES.get(dispatcher);
        if (body == null) return null;
        if (filter != null) return filter.filter(body);
        StoryMuteFilter story = STORIES.get(dispatcher);
        if (story != null) return story.filter(body);
        FollowingMuteFilter following = FOLLOWING.get(dispatcher);
        return following == null ? body : following.filter(body);
    }

    public static void onComplete(Object dispatcher) {
        RESPONSES.remove(dispatcher); FOLLOWING.remove(dispatcher); STORIES.remove(dispatcher);
    }
    public static void onError(Object dispatcher) { onComplete(dispatcher); }
}
