package com.sauti.integration;

/**
 * A post-call delivery that another automatic attempt cannot fix: a setting is missing, or the
 * destination answered with a 4xx such as a rejected token or a bad request. The delivery is marked
 * failed straight away and waits for someone to fix the cause and send it again.
 */
class PermanentDeliveryFailure extends IllegalStateException {
    private final Integer statusCode;

    PermanentDeliveryFailure(String message) {
        this(null, message);
    }

    PermanentDeliveryFailure(Integer statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    Integer statusCode() { return statusCode; }

    /**
     * 4xx answers mean the request itself was refused, except time-outs (408), "too early" (425) and
     * rate limits (429), which are worth another try.
     */
    static boolean isPermanentStatus(int statusCode) {
        return statusCode >= 400 && statusCode < 500 && statusCode != 408 && statusCode != 425 && statusCode != 429;
    }
}
