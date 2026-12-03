package com.likhith.snaplink.ratelimit;

public interface RateLimiter {

    /** Records one request for the client and says whether it is allowed. */
    Decision tryAcquire(String clientKey);

    record Decision(boolean allowed, int limit, int remaining, long retryAfterSeconds) {
    }
}
