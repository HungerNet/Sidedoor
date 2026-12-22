package com.ifamishedx.rconclient.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RconConfigTest {

    @TempDir
    Path directory;

    private RconConfig load() {
        return RconConfig.load(directory, NOPLogger.NOP_LOGGER);
    }

    @Test
    void savesAndLoads() throws Exception {
        RconConfig.Target target = new RconConfig.Target("::1", 25575, "p@ss w0rd!#\u00e9=");
        assertTrue(load().save(target));
        assertEquals(target, load().target());
        assertEquals("[::1]:25575", target.address());
        assertFalse(target.toString().contains("p@ss"));

        Path file = directory.resolve(RconConfig.FILE_NAME);
        assertFalse(Files.readString(file).contains("p@ss"));
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        }
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count());
        }
    }

    /** Written by RCON Client 1.0.0: XOR with the fixed key, then Base64. */
    @Test
    void readsVersion1File() throws Exception {
        Files.writeString(directory.resolve(RconConfig.FILE_NAME), "host=example.com\nport=25575\npassword=LhQMJiY9fA==\n");
        assertEquals(new RconConfig.Target("example.com", 25575, "hunter2"), load().target());
    }

    @Test
    void ignoresBrokenFiles() throws Exception {
        assertNull(load().target());
        for (String content : new String[] {"", "host=a\nport=x\npassword=LgQB\n", "host=a\nport=0\npassword=LgQB\n",
                "host=a\nport=1\npassword=***\n", "host=a\nport=1\n", "host=\\u00zz\n"}) {
            Files.writeString(directory.resolve(RconConfig.FILE_NAME), content);
            assertNull(load().target(), content);
        }
    }
}
