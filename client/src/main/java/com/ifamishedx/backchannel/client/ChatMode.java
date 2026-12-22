package com.ifamishedx.backchannel.client;

/** Where plain chat goes: to the Minecraft server, or to the console of the active server. */
final class ChatMode {

    private volatile boolean console;
    private boolean bypass;

    boolean isConsole() {
        return console;
    }

    void setConsole(boolean console) {
        this.console = console;
    }

    /** Whether the chat message being sent right now belongs to the console. */
    boolean intercepts() {
        return console && !bypass;
    }

    /**
     * Runs {@code send} with interception off. Sending from code fires the same event as the
     * chat screen, so {@code /ac <message>} would otherwise go to the console.
     */
    void bypass(Runnable send) {
        bypass = true;
        try {
            send.run();
        } finally {
            bypass = false;
        }
    }
}
