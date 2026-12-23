<img src="common/src/main/resources/assets/sidedoor/icon.png" width="96" align="right" alt="">

# Sidedoor

Use a Minecraft server's console from chat or its own window. A client-side mod for **Fabric** and **NeoForge** that
connects over **RCON** or [**HungerBridge**](https://github.com/HungerNet/HungerBridge).
Formerly *RCON Client*.

* **Console mode**: chat runs as console commands, with an on-screen indicator so you never mix it up
* **Tab completion** for the server's own commands, including those of its mods and plugins
* **Saved servers**: switch between them with one command, or let the mod pick the right one when
  you join a Minecraft server
* **Several servers at once**: run a command on some or all of them
* **Shortcuts** for commands you use often, and a **hotkey** (F8) for console mode
* **Console window** (F9) with search, filters, history and your servers and shortcuts a click away
* **Live console**, in the window or in chat (HungerBridge)

![Console mode: commands and their output in chat, the mode indicator, and suggestions for the gamemode command](docs/console-mode.png)

![Console window: servers and shortcuts on the left, the live console, and suggestions above the command line](docs/console-window.png)

## Installing

1. Download `Sidedoor-<version>.jar` from the [releases](https://github.com/HungerNet/Sidedoor/releases).
2. Put it into the `mods/` folder of your **client**. On Fabric, add
   [Fabric API](https://modrinth.com/mod/fabric-api) too.
3. Start the game, join a world or server, [add your server](#adding-a-server), and type `/sd list`.

The Minecraft server needs no mod: RCON is part of Minecraft, and HungerBridge is a server plugin
or mod of its own.

## Supported versions

| Minecraft | Fabric | NeoForge | Java |
|---|---|---|---|
| 1.21.11 | ✅ | ✅ | 21+ |
| 26.1.2, 26.2, 26.3, 26.4, 26.4.1 | ✅ | ✅ | 25+ |

**One jar for everything**: the same file works on both loaders and all of these versions.

* Fabric: needs Fabric API and Fabric Loader 0.19.2 or newer. With
  [Mod Menu](https://modrinth.com/mod/modmenu) you get a settings button in the mod list.
* NeoForge: needs nothing else. The settings are behind *Config* in the mod list.

## Adding a server

Use the settings screen (mod list, or `/sd settings`), or a command as below.

### RCON

Set `enable-rcon=true` and `rcon.password` in the server's `server.properties`, restart the server,
then type in chat:

```
/sd server add survival rcon example.com 25575 my password
```

### HungerBridge

Needs [HungerBridge](https://modrinth.com/project/hungerbridge) 5 on the server (an alpha for
now). The policies it comes with do not allow running commands, so add one to the list in its
`policies.yaml`:

```yaml
policies:
  # ...
  - id: console
    default-expiry: 0
    permissions: ["server.run", "server.stream", "players.list"]
```

`server.run` is for commands, `server.stream` for the live console and `players.list` for
completing player names. Then load it and create a token, in the *server's* console:

```
hb reload
hb token create my-name console
```

It prints a pickup path that works once, for five minutes. Put the server's address in front of it:

```
/sd server add survival hungerbridge http://example.com:1913/pickup/...?passkey=...
```

By default HungerBridge accepts connections only from its own machine. To reach it from elsewhere,
change `bind-address` in its `config.yaml` and the `ips` list in its `security.yaml`, then restart
the server.

### Picking a server automatically

Join the Minecraft server and type `/sd server link survival`. From then on, joining it with the same
address switches to the console `survival`, so a command does not end up on the wrong server. On a
Minecraft server without a link, nothing changes. The settings screen has the address too.

## The console window

Open it with **F9**, `/sd console`, or the *Console* button in the settings. With HungerBridge it shows
the server's console live, starting with its latest 200 lines. RCON has no live console, so there you
see the commands you ran and their output.

| | |
|---|---|
| **Tab** | Complete the command. Up and Down choose, Esc closes the list |
| **Up, Down** | Commands you ran before |
| **Ctrl+F** | Search. The buttons next to it show only warnings or errors |
| **Page Up, Page Down**, mouse wheel | Scroll |
| Click or drag, then **Ctrl+C** | Select and copy lines |
| **Esc**, F9 | Close |

Click a server to switch to it, or a shortcut to run it. What the window shows is kept until you close
the game, the latest 2000 entries of each server, and never written to disk.

## Commands

| Command | What it does |
|---|---|
| `/sd` | Console mode: what you type in chat runs as a console command. Anything with a `/` still runs as yourself |
| `/sd <command>` | Run one console command |
| `/ac` | Back to normal chat |
| `/ac <message>` | Send one normal chat message, also while in console mode |
| **F8** | Console mode on or off. Change the key in *Options > Controls*, under *Multiplayer* |
| `/sd console` | Open the console window. Or press **F9**, which you can change in the same place |
| `/sd on <servers> <command>` | Run a command on several servers: names with commas in between (`survival,lobby`), or `all` |
| `/sd run <shortcut> [servers]` | Run a shortcut, on the server in use or on those given |
| `/sd shortcut` | List the shortcuts |
| `/sd shortcut add <name> <command>` | Save a command as a shortcut, or replace one |
| `/sd shortcut remove <name>` | Delete a shortcut |
| `/sd settings` | Open the settings |
| `/sd server` | Help, connection status and current mode |
| `/sd server list` | Saved servers |
| `/sd server use <name>` | Switch to a saved server |
| `/sd server add <name> rcon <host> <port> <password>` | Save an RCON server and switch to it. The password is the rest of the line and may contain spaces and symbols |
| `/sd server add <name> hungerbridge <pickup link>` | Save a HungerBridge server and switch to it. Instead of a link: `<address> <token ID> <token secret>` |
| `/sd server remove <name>` | Forget a saved server |
| `/sd server link <name>` | Pick that server whenever you join the Minecraft server you are on now |
| `/sd server unlink <name>` | No longer pick it automatically |
| `/sd server console` | Live console in chat on or off (HungerBridge only) |

The words `console`, `on`, `run`, `shortcut`, `server` and `settings` after `/sd` belong to the mod. If your
server has a console command that starts with one of them, run it in console mode.

**Good to know**

* The connection is restored automatically when the server restarts. A command that failed midway
  is never repeated on its own, because it may already have run.
* Commands run without asking for confirmation, also dangerous ones such as `stop`.
* Tab completion asks the server's `help` command. It knows every command and its options, but
  not every value: it proposes player names, game modes, and item, block, entity and effect IDs.
* `/sd on` and shortcuts with servers wait until every server has answered (or cannot be reached)
  before the next one starts. If one of the names is wrong, the command runs on none.
* In chat, the live console shows at most 20 lines per second and says how many it skipped.

## Security

* RCON and HungerBridge's HTTP are **not encrypted**. HungerBridge never sends its secret except
  in the pickup answer, but commands and output are readable on the way. Over the internet, use a
  VPN, an SSH tunnel, or (HungerBridge) an HTTPS proxy.
* Passwords and tokens are saved in `config/sidedoor.json`. They are obfuscated, not encrypted:
  anyone who can read the file can recover them. Do not share the file.
* The mod keeps commands with a password or token out of Minecraft's `command_history.txt`. RCON
  Client 1.0.0 did not: delete old `/rcon parameter` lines from that file.

## Coming from RCON Client

Remove the old jar. The server saved in `config/rconclient.properties` is imported as `default`;
the old file is left as it is and no longer used, so you can delete it.

`/rc` and `/rcon` are now `/sd` and `/sd server`; so is `/bdc`, which 2.0-beta.3 and 2.0-beta.4 used
for both. The mod no longer knows the old commands, so Minecraft sends them to the
server you are playing on. Do not type a password after them.

## Problems and ideas

Open an [issue](https://github.com/HungerNet/Sidedoor/issues). What changed in each version is in
the [changelog](CHANGELOG.md); how to build and test the mod is in [BUILDING.md](BUILDING.md).

## License

[GPL-3.0](LICENSE) (`GPL-3.0-only`).
