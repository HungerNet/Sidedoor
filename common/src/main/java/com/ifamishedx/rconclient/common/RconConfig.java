package com.ifamishedx.rconclient.common;

import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.Properties;

/**
 * The RCON server to use, kept in {@code rconclient.properties}.
 *
 * <p>The password is XOR-obfuscated so it is not readable at a glance. That is <em>not</em>
 * encryption: the key is public, so anyone who can read the file can recover the password.
 * Where the file system supports it, only the owner may read the file.
 */
public final class RconConfig {

    public static final String FILE_NAME = "rconclient.properties";

    /** Part of the file format: changing it makes saved passwords unreadable. */
    private static final byte[] OBFUSCATION_KEY = "FabRCONClientMod!2024".getBytes(StandardCharsets.UTF_8);

    /** Complete connection parameters. */
    public record Target(String host, int port, String password) {

        public String address() {
            return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
        }

        /** Without the password, so it cannot end up in a log. */
        @Override
        public String toString() {
            return address();
        }
    }

    private final Path file;
    private final Logger logger;
    private volatile Target target;

    private RconConfig(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** Reads {@code directory/rconclient.properties}; a missing or incomplete file means "not configured". */
    public static RconConfig load(Path directory, Logger logger) {
        RconConfig config = new RconConfig(directory.resolve(FILE_NAME), logger);
        config.target = config.read();
        return config;
    }

    /** The configured server, or {@code null}. */
    public Target target() {
        return target;
    }

    private Target read() {
        if (!Files.exists(file)) return null;
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IOException | IllegalArgumentException e) {
            logger.error("Could not read {}: {}", file, e.toString());
            return null;
        }
        String host = properties.getProperty("host", "").trim();
        String port = properties.getProperty("port", "").trim();
        String password = properties.getProperty("password", "").trim();
        if (host.isEmpty() || port.isEmpty() || password.isEmpty()) return null;
        try {
            int number = Integer.parseInt(port);
            if (number < 1 || number > 65535) throw new IllegalArgumentException("port " + number + " is out of range");
            return new Target(host, number, deobfuscate(password));
        } catch (IllegalArgumentException e) { // bad number or bad Base64
            logger.warn("Ignoring {}: {}. Set the parameters again with /rcon parameter.", file, e.getMessage());
            return null;
        }
    }

    /** Uses {@code target} from now on and writes it to disk; {@code false} if writing failed. */
    public boolean save(Target target) {
        this.target = target;
        Properties properties = new Properties();
        properties.setProperty("host", target.host());
        properties.setProperty("port", Integer.toString(target.port()));
        properties.setProperty("password", obfuscate(target.password()));
        Path temporary = file.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.deleteIfExists(temporary);
            Files.createFile(temporary);
            if (Files.getFileStore(temporary).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString("rw-------"));
            }
            try (OutputStream out = Files.newOutputStream(temporary)) {
                properties.store(out, "RCON Client. The password is obfuscated, NOT encrypted: do not share this file.");
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            logger.error("Could not save {}: {}", file, e.toString());
            return false;
        }
    }

    static String obfuscate(String password) {
        return Base64.getEncoder().encodeToString(xor(password.getBytes(StandardCharsets.UTF_8)));
    }

    static String deobfuscate(String encoded) {
        return new String(xor(Base64.getDecoder().decode(encoded)), StandardCharsets.UTF_8);
    }

    private static byte[] xor(byte[] bytes) {
        byte[] result = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            result[i] = (byte) (bytes[i] ^ OBFUSCATION_KEY[i % OBFUSCATION_KEY.length]);
        }
        return result;
    }
}
