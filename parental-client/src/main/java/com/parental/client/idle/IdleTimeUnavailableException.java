package com.parental.client.idle;

/** Idle input time could not be read from the current operating system session. */
public class IdleTimeUnavailableException extends Exception {

    public IdleTimeUnavailableException(String message) {
        super(message);
    }

    public IdleTimeUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
