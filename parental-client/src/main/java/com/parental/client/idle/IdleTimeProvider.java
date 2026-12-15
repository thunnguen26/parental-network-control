package com.parental.client.idle;

/** Reads the duration since the last local keyboard or mouse input. */
@FunctionalInterface
public interface IdleTimeProvider {
    long getIdleMillis() throws IdleTimeUnavailableException;
}
