package com.ifamishedx.sidedoor.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {

    private static final String SECRET = "00112233445566778899aabbccddeeff".repeat(2);
    private static final SavedServer RCON = new SavedServer("survival", new Endpoint.Rcon("::1", 25575, "p@ss w0rd!#\u00e9="));
    private static final SavedServer BRIDGE = new SavedServer("lobby", new Endpoint.HungerBridge("http://example.com:1913/x", "me", SECRET));

    @TempDir
    Path directory;

    private Config load() {
        return Config.load(directory, NOPLogger.NOP_LOGGER);
    }

    @Test
    void savesAndLoads() throws Exception {
        Config config = load();
        assertTrue(config.put(null, RCON));
        assertTrue(config.put(null, BRIDGE));
        assertEquals(RCON, config.active(), "the first server becomes active");
        config.setActive("LOBBY");
        config.setIndicator(false);

        assertEquals(List.of(RCON, BRIDGE), load().servers());
        assertEquals(BRIDGE, load().active());
        assertFalse(load().indicator());
        assertEquals("[::1]:25575", RCON.endpoint().address());
        assertEquals("http://example.com:1913", BRIDGE.endpoint().address());
        assertFalse((RCON.toString() + BRIDGE).matches(".*(p@ss|0011).*"));

        Path file = directory.resolve(Config.FILE_NAME);
        String content = Files.readString(file);
        assertFalse(content.contains("p@ss") || content.contains("0011"));
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        }
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void renamesReplacesAndRemoves() {
        Config config = load();
        config.put(null, RCON);
        config.put(null, BRIDGE);
        SavedServer renamed = new SavedServer("Creative", RCON.endpoint());
        config.put("survival", renamed);
        assertEquals(List.of(renamed, BRIDGE), config.servers());
        assertEquals(renamed, config.active(), "a renamed server stays active");
        SavedServer replacement = new SavedServer("LOBBY", RCON.endpoint());
        config.put("creative", replacement);
        assertEquals(List.of(replacement), config.servers(), "names are unique, ignoring case");
        config.remove("lobby");
        assertNull(load().active());
        assertEquals(List.of(), load().servers());
    }

    @Test
    void linksServersToMinecraftAddresses() {
        Config config = load();
        config.put(null, RCON.linkedTo(" Play.Example.com:25565 "));
        config.put(null, BRIDGE.linkedTo("play.example.com:25570"));
        assertEquals(RCON.name(), load().linkedTo("play.example.com").name(), "case and the default port do not matter");
        assertEquals(BRIDGE.name(), load().linkedTo("PLAY.example.com:25570").name());
        assertNull(config.linkedTo("example.com"));
        assertNull(config.linkedTo(""), "servers without a link match nothing");

        config.put(null, BRIDGE.linkedTo("play.example.com"));
        assertEquals(BRIDGE.name(), config.linkedTo("play.example.com").name());
        assertEquals("", config.find(RCON.name()).gameAddress(), "an address picks one server only");
    }

    @Test
    void savesShortcuts() {
        Config config = load();
        config.putShortcut("Warn", "say \"5 minutes\"");
        config.putShortcut("back", "say back");
        config.putShortcut("warn", "say 1 minute");
        assertEquals("{back=say back, warn=say 1 minute}", load().shortcuts().toString(), "names ignore case");
        assertEquals("say 1 minute", load().shortcuts().get("WARN"));
        config.removeShortcut("WARN");
        assertEquals("{back=say back}", load().shortcuts().toString());
    }

    /** Written by RCON Client 1.0.0: XOR with the fixed key, then Base64. */
    @Test
    void importsVersion1File() throws Exception {
        Files.writeString(directory.resolve(Config.OLD_FILE_NAME), "host=example.com\nport=25575\npassword=LhQMJiY9fA==\n");
        SavedServer expected = new SavedServer("default", new Endpoint.Rcon("example.com", 25575, "hunter2"));
        assertEquals(expected, load().active());
        load().remove("default");
        assertNull(load().active(), "imported once only");
    }

    @Test
    void survivesBrokenFiles() throws Exception {
        assertNull(load().active());
        for (String old : new String[] {"", "host=a\nport=x\npassword=LgQB\n", "host=a\nport=0\npassword=LgQB\n",
                "host=a\nport=1\npassword=***\n", "host=a\nport=1\n", "host=\\u00zz\n"}) {
            Files.writeString(directory.resolve(Config.OLD_FILE_NAME), old);
            assertNull(load().active(), old);
            Files.deleteIfExists(directory.resolve(Config.FILE_NAME));
        }
        Files.deleteIfExists(directory.resolve(Config.OLD_FILE_NAME));
        for (String content : new String[] {"", "{", "[]", "3", "{\"servers\":3}", "{\"active\":{}}", "{\"indicator\":[]}"}) {
            Files.writeString(directory.resolve(Config.FILE_NAME), content);
            assertEquals(List.of(), load().servers(), content);
        }

        Files.deleteIfExists(directory.resolve(Config.FILE_NAME));
        load().put(null, RCON);
        String good = Files.readString(directory.resolve(Config.FILE_NAME));
        Files.writeString(directory.resolve(Config.FILE_NAME), good.replace("\"servers\": [",
                "\"servers\": [{\"type\":\"carrier pigeon\"},{},7,{\"name\":\"a b\",\"type\":\"rcon\",\"host\":\"h\",\"port\":1,\"password\":\"LgQB\"},"));
        assertEquals(List.of(RCON), load().servers(), "one bad entry does not take the others with it");
    }

    @Test
    void keepsACopyOfWhatItIgnores() throws Exception {
        Path file = directory.resolve(Config.FILE_NAME);
        Path copy = directory.resolve(Config.FILE_NAME + ".bak");
        load().put(null, RCON);
        String good = Files.readString(file);
        load();
        assertFalse(Files.exists(copy), "nothing was ignored");
        for (String edited : List.of(good.replace("\"servers\": [", "\"servers\": [{\"name\": \"typed\", \"type\": \"rcon\", \"password\": \"plain text\"},"),
                good.replace("\"shortcuts\": {", "\"shortcuts\": {\"two words\": \"say hi\""))) {
            assertNotEquals(good, edited);
            Files.writeString(file, edited);
            Config config = load();
            assertEquals(List.of(RCON), config.servers());
            config.setIndicator(false);
            assertEquals(edited, Files.readString(copy));
        }
    }

    @Test
    void validates() {
        for (String name : List.of("", "a b", "a/b", "x".repeat(33))) {
            assertThrows(IllegalArgumentException.class, () -> new SavedServer(name, RCON.endpoint()), name);
        }
        for (String url : List.of("", "example.com", "ftp://a", "http://", "http://a b", "http://user@a")) {
            assertThrows(IllegalArgumentException.class, () -> new Endpoint.HungerBridge(url, "id", SECRET), url);
        }
        assertThrows(IllegalArgumentException.class, () -> new Endpoint.HungerBridge("http://a", "id", "abc"));
        assertThrows(IllegalArgumentException.class, () -> new Endpoint.Rcon("a", 70000, "pw"));
        assertEquals("https://[::1]:1913", Endpoint.HungerBridge.baseUrl(" HTTPS://[::1]:1913/pickup/x?passkey=1 "));
    }
}
