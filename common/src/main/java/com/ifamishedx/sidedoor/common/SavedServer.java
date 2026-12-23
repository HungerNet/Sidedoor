package com.ifamishedx.sidedoor.common;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A named entry of the server list. Joining the Minecraft server at {@code gameAddress} picks it;
 * empty if it is not linked to one.
 */
public record SavedServer(String name, Endpoint endpoint, String gameAddress) {

    /** What Brigadier reads as one unquoted word, so every name can be typed in commands. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.+-]{1,32}");
    private static final String DEFAULT_GAME_PORT = ":25565";

    public SavedServer {
        if (!isName(name)) throw new IllegalArgumentException("A server name has 1 to 32 letters, digits or _ - . +");
        gameAddress = normalize(gameAddress);
    }

    public SavedServer(String name, Endpoint endpoint) {
        this(name, endpoint, "");
    }

    static boolean isName(String name) {
        return NAME.matcher(name).matches();
    }

    public SavedServer linkedTo(String gameAddress) {
        return new SavedServer(name, endpoint, gameAddress);
    }

    /** Whether it is the same console with the same login. The link may differ. */
    boolean sameConsole(SavedServer other) {
        return other != null && name.equals(other.name) && endpoint.equals(other.endpoint);
    }

    /** One spelling for addresses that Minecraft treats as the same. */
    static String normalize(String gameAddress) {
        String address = gameAddress.strip().toLowerCase(Locale.ROOT);
        return address.endsWith(DEFAULT_GAME_PORT) ? address.substring(0, address.length() - DEFAULT_GAME_PORT.length()) : address;
    }
}
