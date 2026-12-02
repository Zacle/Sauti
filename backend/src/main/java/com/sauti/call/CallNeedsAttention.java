package com.sauti.call;

import java.util.UUID;

/**
 * A call the business should hear about, published once the change that caused it is saved. The
 * notification module turns it into a bell alert and, for some kinds, an email. Publishing the same call and
 * kind more than once is harmless: it alerts once.
 */
public record CallNeedsAttention(UUID callId, String kind) {
    /** An inbound call Sauti could not answer. */
    public static final String MISSED = "missed";
    /** The caller asked for a person and the transfer did not connect. */
    public static final String TRANSFER_FAILED = "transfer_failed";
    /** A call after hours that played the closed message or took a message. */
    public static final String AFTER_HOURS = "after_hours";

    public static CallNeedsAttention missed(UUID callId) { return new CallNeedsAttention(callId, MISSED); }
    public static CallNeedsAttention transferFailed(UUID callId) { return new CallNeedsAttention(callId, TRANSFER_FAILED); }
    public static CallNeedsAttention afterHours(UUID callId) { return new CallNeedsAttention(callId, AFTER_HOURS); }
}
