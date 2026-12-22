package com.ifamishedx.backchannel.common;

import java.util.List;

/** Proposals for the last word of a command, which starts at index {@code start}. */
public record Completion(int start, List<String> values) {

    public static final Completion NONE = new Completion(0, List.of());
}
