package com.ifamishedx.backchannel.common;

import java.util.List;

/**
 * An authenticated connection to a server's console. Used from {@link ConsoleService}'s worker
 * thread only, except {@link #close()} and {@link #isClosed()}.
 */
public interface Connection extends AutoCloseable {

    /**
     * Runs a command and returns its output. Throws if it was not run, or if that is unknown;
     * a command is never repeated.
     */
    String execute(String command) throws ConsoleException;

    /** Names of the players on that server. */
    List<String> players() throws ConsoleException;

    /** Whether a command can be sent. If not, reconnect first. */
    boolean isUsable();

    boolean isClosed();

    /** Safe from any thread; aborts a request in progress where possible. */
    @Override
    void close();
}
