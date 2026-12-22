package com.ifamishedx.backchannel.common;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Completes commands of a server that offers no completion over its console connection, by
 * reading its {@code help} command: {@code help <words so far>} answers with the usage of
 * everything that can follow, such as {@code /time set (day|midnight)} or
 * {@code /execute as <targets> -> execute}. Every Minecraft server has it, and it knows
 * commands of mods and plugins too.
 *
 * <p>Answers are cached, so a command costs about one request per word. Not thread-safe.
 */
final class HelpCompleter {

    /** Enough for any command a person types; a pasted one longer than this gets no proposals. */
    private static final int MAX_WORDS = 40;
    private static final long PLAYERS_AGE_NANOS = 5_000_000_000L;
    private static final Pattern ROOT_USAGE = Pattern.compile("/(/?[^/]+)");
    private static final Pattern COORDINATE = Pattern.compile("[~^][-+0-9.]*|[-+]?[0-9.]+");
    private static final List<String> GAME_MODES = List.of("survival", "creative", "adventure", "spectator");
    private static final List<String> SELECTORS = List.of("@a", "@e", "@p", "@r");

    private final Connection connection;
    /** Values the client knows for an argument name, such as item IDs for "item". */
    private final Function<String, List<String>> argumentValues;
    private final Map<String, List<Usage>> cache = new HashMap<>();
    private String help;
    private List<String> players;
    private long playersFetched;

    HelpCompleter(Connection connection, Function<String, List<String>> argumentValues) {
        this.connection = connection;
        this.argumentValues = argumentValues;
    }

    /** One thing that can come next: a literal or {@code <argument>}, and what follows it. */
    record Usage(String word, List<String> rest) {

        boolean isArgument() {
            return word.startsWith("<");
        }

        /** The command a redirect continues with, "" for any command, or null if it is not one. */
        String redirect() {
            if (rest.size() == 1 && rest.get(0).equals("...")) return "";
            return rest.size() == 2 && rest.get(0).equals("->") ? rest.get(1) : null;
        }
    }

    Completion complete(String input) throws ConsoleException {
        int slash = input.startsWith("/") ? 1 : 0;
        List<String> words = split(input.substring(slash));
        if (words.size() > MAX_WORDS) return Completion.NONE;
        String partial = words.remove(words.size() - 1);

        // "help execute as @a run give" shows nothing: help does not follow redirects. So walk
        // the words, and start over at the target of each redirect.
        String state = "";
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (word.isEmpty()) return Completion.NONE;
            Usage usage = match(usages(state), word);
            if (usage == null || usage.rest().isEmpty()) return Completion.NONE;
            if (usage.redirect() == null) {
                state = state.isEmpty() ? word : state + " " + word;
                continue;
            }
            state = usage.redirect();
            if (usage.isArgument() && COORDINATE.matcher(word).matches()) {
                while (i + 1 < words.size() && COORDINATE.matcher(words.get(i + 1)).matches()) i++;
            }
        }

        Set<String> values = new LinkedHashSet<>();
        for (Usage usage : usages(state)) {
            if (!usage.isArgument()) {
                if (startsWith(usage.word(), 0, partial)) values.add(usage.word());
                continue;
            }
            for (String value : values(usage.word().substring(1, usage.word().length() - 1))) {
                // As Minecraft does it: the namespace of an ID may be left out.
                if (startsWith(value, 0, partial) || startsWith(value, value.indexOf(':') + 1, partial)) values.add(value);
            }
        }
        return new Completion(input.length() - partial.length(), List.copyOf(values));
    }

    private static Usage match(List<Usage> usages, String word) {
        for (Usage usage : usages) {
            if (!usage.isArgument() && usage.word().equals(word)) return usage;
        }
        for (Usage usage : usages) {
            if (usage.isArgument()) return usage;
        }
        return null;
    }

    private static boolean startsWith(String value, int offset, String partial) {
        return value.regionMatches(true, offset, partial, 0, partial.length());
    }

    private List<String> values(String argument) throws ConsoleException {
        switch (argument) {
            case "target", "targets", "player", "players", "destination", "viewers", "members" -> {
                long now = System.nanoTime();
                if (players == null || now - playersFetched > PLAYERS_AGE_NANOS) {
                    players = connection.players();
                    playersFetched = now;
                }
                List<String> values = new ArrayList<>(players);
                values.addAll(SELECTORS);
                return values;
            }
            case "gamemode" -> {
                return GAME_MODES;
            }
            default -> {
                return argumentValues.apply(argument);
            }
        }
    }

    // --- help output --------------------------------------------------------------------------

    private List<Usage> usages(String command) throws ConsoleException {
        List<Usage> cached = cache.get(command);
        if (cached != null) return cached;
        if (help == null) {
            // Paper replaces "help" with a paged one; the original keeps its namespace there.
            help = connection.execute("minecraft:help").startsWith("/") ? "minecraft:help" : "help";
        }
        List<Usage> usages = parse(command, connection.execute(command.isEmpty() ? help : help + " " + command));
        cache.put(command, usages);
        return usages;
    }

    /** Over RCON the lines arrive without any separator: {@code /a <x>/b <y>/c}. */
    static List<Usage> parse(String command, String output) {
        String text = output.replaceAll("\u00a7.|[\r\n]", "");
        if (!text.startsWith("/")) return List.of();
        List<String> usages = new ArrayList<>();
        if (command.isEmpty()) {
            Matcher matcher = ROOT_USAGE.matcher(text);
            while (matcher.find()) usages.add(matcher.group(1));
        } else {
            for (String usage : text.split(Pattern.quote("/" + command + " "))) {
                if (!usage.isBlank()) usages.add(usage);
            }
        }
        List<Usage> result = new ArrayList<>();
        for (String usage : usages) {
            List<String> parts = split(usage.strip());
            String first = parts.get(0);
            // "[<count>]", "[a b]": optional
            if (first.startsWith("[") && first.endsWith("]")) {
                List<String> inner = split(first.substring(1, first.length() - 1));
                inner.addAll(parts.subList(1, parts.size()));
                parts = inner;
                first = parts.get(0);
            }
            if (first.isEmpty()) continue;
            List<String> rest = List.copyOf(parts.subList(1, parts.size()));
            if (first.startsWith("(") && first.endsWith(")")) {
                for (String word : first.substring(1, first.length() - 1).split("\\|")) result.add(new Usage(word, List.of("?")));
            } else {
                result.add(new Usage(first, rest));
            }
        }
        return List.copyOf(result);
    }

    /** Splits at each space outside quotes and brackets. Always ends with the word being typed. */
    static List<String> split(String text) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ' && depth == 0 && quote == 0) {
                words.add(word.toString());
                word.setLength(0);
                continue;
            }
            word.append(c);
            if (quote != 0) {
                if (c == '\\' && i + 1 < text.length()) word.append(text.charAt(++i));
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'' && depth > 0) {
                quote = c;
            } else if (c == '[' || c == '{' || c == '(') {
                depth++;
            } else if (c == ']' || c == '}' || c == ')') {
                if (depth > 0) depth--;
            }
        }
        words.add(word.toString());
        return words;
    }
}
