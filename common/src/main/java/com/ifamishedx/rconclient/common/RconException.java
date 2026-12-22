package com.ifamishedx.rconclient.common;

/** An RCON operation failed. The message is written for the player who ran the command. */
public final class RconException extends Exception {

    public RconException(String message) {
        super(message);
    }

    public RconException(String message, Throwable cause) {
        super(message, cause);
    }
}
