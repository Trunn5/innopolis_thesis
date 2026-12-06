package com.innopolis.thesis.benchmark.harness;

/** A request-level timeout, distinct from an implementation failure. */
public final class RequestTimedOutException extends Exception {

    public RequestTimedOutException() {
        super("request timed out");
    }
}
