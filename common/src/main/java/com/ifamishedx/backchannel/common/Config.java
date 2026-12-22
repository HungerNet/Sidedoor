package com.ifamishedx.backchannel.common;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;

/**
 * The saved servers and settings, kept in {@code backchannel.json}. Thread-safe.
 *
 * <p>Passwords and token secrets are XOR-obfuscated so they are not readable at a glance. That is
 * <em>not</em> encryption: the key is public, so anyone who can read the file can recover them.
 * Where the file system supports it, only the owner may read the file.
 */
public final class Config {

    public static final String FILE_NAME = "backchannel.json";
    /** Written by RCON Client 1.x, this mod's former name. */
    static final String OLD_FILE_NAME = "rconclient.properties";
    static final String DEFAULT_NAME = "default";

    /** Part of the file format: changing it makes saved passwords unreadable. */
    private static final byte[] OBFUSCATION_KEY = "FabRCONClientMod!2024".getBytes(StandardCharsets.UTF_8);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private final Logger logger;
    private final List<SavedServer> servers = new ArrayList<>();
    private String active;
    private boolean indicator = true;

    private Config(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** Reads the file in {@code directory}, or imports the one of RCON Client 1.x. */
    public static Config load(Path directory, Logger logger) {
        Config config = new Config(directory.resolve(FILE_NAME), logger);
        if (Files.exists(config.file)) config.read();
        else config.importOld(directory.resolve(OLD_FILE_NAME));
        return config;
    }

    // --- servers ------------------------------------------------------------------------------

    public synchronized List<SavedServer> servers() {
        return List.copyOf(servers);
    }

    /** The saved server with that name (ignoring case), or {@code null}. */
    public synchronized SavedServer find(String name) {
        for (SavedServer server : servers) {
            if (server.name().equalsIgnoreCase(name)) return server;
        }
        return null;
    }

    /** The server commands go to, or {@code null}. */
    public synchronized SavedServer active() {
        return active == null ? null : find(active);
    }

    public synchronized boolean setActive(String name) {
        SavedServer server = find(name);
        if (server != null) active = server.name();
        return save();
    }

    /**
     * Adds {@code server}, in the place of the one called {@code oldName} if there is one, and of
     * any other with the same name. {@code false} if it could not be written to disk.
     */
    public synchronized boolean put(String oldName, SavedServer server) {
        SavedServer replaced = oldName == null ? null : find(oldName);
        if (replaced == null) replaced = find(server.name());
        boolean wasActive = replaced != null && replaced.name().equals(active);
        int index = replaced == null ? servers.size() : servers.indexOf(replaced);
        servers.remove(replaced);
        servers.add(index, server);
        servers.removeIf(other -> other != server && other.name().equalsIgnoreCase(server.name()));
        if (wasActive || active() == null) active = server.name();
        return save();
    }

    public synchronized boolean remove(String name) {
        SavedServer server = find(name);
        servers.remove(server);
        if (server != null && server.name().equals(active)) active = null;
        return save();
    }

    // --- settings -----------------------------------------------------------------------------

    /** Whether the on-screen indicator shows console mode. */
    public synchronized boolean indicator() {
        return indicator;
    }

    public synchronized boolean setIndicator(boolean indicator) {
        this.indicator = indicator;
        return save();
    }

    // --- file ---------------------------------------------------------------------------------

    private void read() {
        try {
            JsonObject root = GSON.fromJson(Files.readString(file), JsonObject.class);
            if (root == null) return;
            if (root.has("indicator")) indicator = root.get("indicator").getAsBoolean();
            if (root.has("active")) active = root.get("active").getAsString();
            if (root.has("servers")) {
                for (JsonElement element : root.getAsJsonArray("servers")) readServer(element);
            }
        } catch (IOException | JsonParseException | IllegalStateException | UnsupportedOperationException | ClassCastException e) {
            logger.error("Could not read {}: {}. Saving changes will replace it; a copy is kept as {}.bak.", file, e.toString(), FILE_NAME);
            try {
                Files.copy(file, file.resolveSibling(FILE_NAME + ".bak"),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            } catch (IOException copy) {
                logger.error("Could not copy {}: {}", file, copy.toString());
            }
        }
    }

    /** One bad entry must not take the others with it. */
    private void readServer(JsonElement element) {
        try {
            JsonObject json = element.getAsJsonObject();
            String type = json.get("type").getAsString();
            Endpoint endpoint = switch (type) {
                case "rcon" -> new Endpoint.Rcon(json.get("host").getAsString(), json.get("port").getAsInt(),
                        deobfuscate(json.get("password").getAsString()));
                case "hungerbridge" -> new Endpoint.HungerBridge(json.get("url").getAsString(), json.get("token_id").getAsString(),
                        deobfuscate(json.get("token_secret").getAsString()));
                default -> throw new IllegalArgumentException("unknown type " + type);
            };
            servers.add(new SavedServer(json.get("name").getAsString(), endpoint));
        } catch (RuntimeException e) { // missing field, wrong type, or refused by a constructor
            logger.warn("Ignoring an invalid server in {}: {}", file, e.getMessage());
        }
    }

    private void importOld(Path old) {
        if (!Files.exists(old)) return;
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(old)) {
            properties.load(in);
            put(null, new SavedServer(DEFAULT_NAME, new Endpoint.Rcon(properties.getProperty("host", "").trim(),
                    Integer.parseInt(properties.getProperty("port", "").trim()),
                    deobfuscate(properties.getProperty("password", "").trim()))));
            logger.info("Imported the server in {} as \"{}\". The old file is no longer used.", old, DEFAULT_NAME);
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("Could not import {}: {}", old, e.getMessage());
        }
    }

    private boolean save() {
        JsonObject root = new JsonObject();
        root.addProperty("_note", "Passwords and secrets are obfuscated, NOT encrypted: do not share this file.");
        if (active() != null) root.addProperty("active", active);
        root.addProperty("indicator", indicator);
        JsonArray list = new JsonArray();
        for (SavedServer server : servers) {
            JsonObject json = new JsonObject();
            json.addProperty("name", server.name());
            if (server.endpoint() instanceof Endpoint.Rcon rcon) {
                json.addProperty("type", "rcon");
                json.addProperty("host", rcon.host());
                json.addProperty("port", rcon.port());
                json.addProperty("password", obfuscate(rcon.password()));
            } else if (server.endpoint() instanceof Endpoint.HungerBridge bridge) {
                json.addProperty("type", "hungerbridge");
                json.addProperty("url", bridge.url());
                json.addProperty("token_id", bridge.tokenId());
                json.addProperty("token_secret", obfuscate(bridge.secret()));
            }
            list.add(json);
        }
        root.add("servers", list);

        Path temporary = file.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.deleteIfExists(temporary);
            Files.createFile(temporary);
            if (Files.getFileStore(temporary).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString("rw-------"));
            }
            Files.writeString(temporary, GSON.toJson(root));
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

    static String obfuscate(String secret) {
        return Base64.getEncoder().encodeToString(xor(secret.getBytes(StandardCharsets.UTF_8)));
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
