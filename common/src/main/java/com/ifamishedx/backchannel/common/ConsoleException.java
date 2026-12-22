package com.ifamishedx.backchannel.common;

/** Talking to the server's console failed. The message is written for the player who ran the command. */
public final class ConsoleException extends Exception {

    public ConsoleException(String message) {
        super(message);
    }

    public ConsoleException(String message, Throwable cause) {
        super(message, cause);
    }
}
