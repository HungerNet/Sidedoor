# Changelog

## 2.0-beta.6

### New
* **Console window**: press F9 (can be changed in the controls) or type `/sd console`.
  * Shows the server's console live with HungerBridge, and your commands and their output with RCON.
  * Search, filters for warnings and errors, and long stack traces folded.
  * A command line with completion and history.
  * Switch servers and run shortcuts with a click.
  * Select lines and copy them.

## 2.0-beta.5

### Changed
* **`/bdc` is now `/sd`**, with the same words after it: `/sd server`, `/sd on`, `/sd run` and so on.
  `/ac` stays.

## 2.0-beta.4

### Fixed
* The live console comes back by itself after a restart of a server behind a proxy. When the proxy
  answered in the meantime (502, 503), it turned itself off for good.
* A server or shortcut in the config file that can't be read is no longer lost with the next change:
  a copy of the file is kept as `sidedoor.json.bak`.

## 2.0-beta.3

### New
* The right server is picked when you join a Minecraft server: `/bdc server link <name>`, or the
  address in the settings.
* Run a command on several servers at once: `/bdc on survival,lobby <command>` or `/bdc on all <command>`.
* Shortcuts for commands you use often: `/bdc shortcut add <name> <command>`, then `/bdc run <name>`.
* Hotkey for console mode: F8, can be changed in the controls.
* An icon.

### Changed
* **`/rc` and `/rcon` are now `/bdc`.** `/ac` stays.
  * `/rc` and `/rc <command>` are `/bdc` and `/bdc <command>`.
  * `/rcon` with `list`, `use`, `add`, `remove` and `console` is `/bdc server` with the same words.
  * `/rcon config` is `/bdc settings`.
  * `/rcon parameter`, from RCON Client 1.0.0, is gone. Use `/bdc server add <name> rcon`.

## 2.0-beta.2

### Fixed
* Tab completion could crash the game: suggestions were drawn outside the game's own thread.

## 2.0-beta.1

RCON Client is now **Sidedoor**. One universal jar for Fabric and NeoForge clients on Minecraft
1.21.11, 26.1.2, 26.2, 26.3, 26.4 and 26.4.1.

### New
* NeoForge support.
* HungerBridge as a second connection type: signed requests instead of a password, pairing with a
  pickup link, and the server's live console in chat (`/rcon console`).
* Saved servers: `/rcon add`, `use`, `remove` and `list`.
* Tab completion of the server's commands, in `/rc` and in console mode.
* An on-screen indicator while chat goes to the console. It can be turned off.
* Settings screen: Mod Menu (Fabric), the mod list (NeoForge) or `/rcon config`.
* Joining a server while still in console mode shows a reminder.
* The license is GPL-3.0. The mod said MIT before, but had no license text.

### Fixed
* `/ac <message>` in console mode ran the message as a command instead of sending it to chat.
* Responses longer than 4096 characters were cut off, and every later command showed the rest of
  an earlier response instead of its own.
* Responses with many non-ASCII characters or color codes broke the connection.
* Passwords could contain only letters, digits and `_ - . +`. Now any character works, and the
  host may be a quoted IPv6 address.
* The password was saved in plain text in Minecraft's `command_history.txt`. New entries are kept
  out; **delete old `/rcon parameter` lines from that file yourself.**
* In console mode, failed commands were shown as "(no response)". Errors now say what went wrong.
* After a server restart, the first command failed. The client now reconnects before sending it.
* Commands sent in quick succession could run in the wrong order.
* Closing the game could hang while a command was waiting for its answer.
* Commands too long for RCON made the server drop the connection. They are now refused.

### Changed
* The mod ID is `sidedoor` and the config `config/sidedoor.json`. The server saved by RCON
  Client is imported as `default`; `/rcon parameter` still works.
* The config file is readable only by its owner (where the file system supports it) and is written
  atomically.
* Requires Fabric Loader 0.19.2 or newer on Fabric.
