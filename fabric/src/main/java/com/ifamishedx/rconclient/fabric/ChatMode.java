package com.ifamishedx.rconclient.fabric;

/** Where plain chat goes: to the Minecraft server, or to the RCON server as commands. */
final class ChatMode {

    private volatile boolean rcon;
    private boolean bypass;

    boolean isRcon() {
        return rcon;
    }

    void setRcon(boolean rcon) {
        this.rcon = rcon;
    }

    /** Whether the chat message being sent right now belongs to RCON. */
    boolean intercepts() {
        return rcon && !bypass;
    }

    /**
     * Runs {@code send} with interception off. {@code ClientPacketListener.sendChat} fires the
     * same event as the chat screen, so {@code /ac <message>} would otherwise be sent to RCON.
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
