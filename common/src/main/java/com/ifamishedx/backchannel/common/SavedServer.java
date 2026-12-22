package com.ifamishedx.backchannel.common;

import java.util.regex.Pattern;

/** A named entry of the server list. */
public record SavedServer(String name, Endpoint endpoint) {

    /** What Brigadier reads as one unquoted word, so every name can be typed in commands. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.+-]{1,32}");

    public SavedServer {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("A server name has 1 to 32 letters, digits or _ - . +");
        }
    }
}
