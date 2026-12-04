package io.kuul.web;

/** Request attribute names shared by the filters and the controllers. */
public final class RequestAttributes {

    /** The caller's key id ({@code key-…}); also the default user id. */
    public static final String ACTOR = "kuul.actor";

    /** The end user a request acts for, when known (audit {@code user_id}). */
    public static final String USER_ID = "kuul.userId";

    /** The profile a request uses, when known (audit {@code profile}). */
    public static final String PROFILE = "kuul.profile";

    /** The request's trace id. */
    public static final String TRACE_ID = "kuul.traceId";

    private RequestAttributes() {}
}
