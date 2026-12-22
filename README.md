# RCON Client

Send RCON commands to a Minecraft server from chat. Works as a client-side **Fabric** mod, or as
a **Paper / Purpur / Folia** plugin that gives operators the same commands without a mod.

## Supported platforms

| Minecraft | Fabric client | Paper / Purpur | Folia | Java |
|---|---|---|---|---|
| 1.21.11 | ✅ | ✅ | ✅ | 21+ |
| 26.1.2, 26.2, 26.3 | ✅ | ✅ | ✅ | 25+ |
| 26.4, 26.4.1 | ✅ | ✅ | ⏳ | 25+ |

**One jar for everything**: put the same `RCON-Client-<version>.jar` into `mods/` (Fabric client,
with [Fabric API](https://modrinth.com/mod/fabric-api) and Fabric Loader 0.19.2+) or into
`plugins/` (server). ⏳ = Folia has not published that version yet. Forge and NeoForge are not
supported.

You need it in one place only. If both are installed, the mod's commands win on your client.

## Commands

| Command | What it does |
|---|---|
| `/rcon` | Help, connection status and current chat mode |
| `/rcon parameter <host> <port> <password>` | Save the RCON server and connect. The password is the rest of the line and may contain spaces and symbols |
| `/rc <command>` | Run one RCON command |
| `/rc` | RCON mode: everything you type in chat runs as an RCON command |
| `/ac <message>` | Send one normal chat message, also while in RCON mode |
| `/ac` | Back to normal chat |

The connection is restored automatically when the server restarts. A command that failed midway
is never repeated on its own, because it may already have run.

### On a server (Paper / Purpur / Folia)

* Set the RCON server from the **console**: `rcon parameter <host> <port> <password>`. Players
  cannot, because the server logs every command they enter, including the password.
* All players share that one connection. Everyone with the permission `rconclient.use` (default:
  operators) can run **any** command on the RCON server. Who ran what is written to the log.
* RCON mode is per player and ends when they leave.

## Security

* RCON is **not encrypted**. Over the internet, use it through a VPN or an SSH tunnel.
* The password is saved in `config/rconclient.properties` (mod) or
  `plugins/RCONClient/rconclient.properties` (plugin). It is obfuscated, not encrypted: anyone who
  can read the file can recover it. Do not share the file.
* The mod keeps `/rcon parameter` out of Minecraft's `command_history.txt`. Version 1.0.0 did
  not: delete old entries from that file.

## Building

See [BUILDING.md](BUILDING.md).
