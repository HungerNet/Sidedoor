# Changelog

## 2.0.0-beta.1

One universal jar: a Fabric client mod and a Paper / Purpur / Folia plugin, for Minecraft 1.21.11,
26.1.2, 26.2, 26.3, 26.4 and 26.4.1 (Folia up to 26.3).

### New
* Paper, Purpur and Folia plugin with the same commands (permission `rconclient.use`).
* Joining a server while still in RCON mode shows a reminder.

### Fixed
* `/ac <message>` in RCON mode ran the message as an RCON command instead of sending it to chat.
* Responses longer than 4096 characters were cut off, and every later command showed the rest of
  an earlier response instead of its own.
* Responses with many non-ASCII characters or color codes broke the connection.
* Passwords could contain only letters, digits and `_ - . +`. Now any character works, and the
  host may be a quoted IPv6 address.
* The password was saved in plain text in Minecraft's `command_history.txt`. New entries are kept
  out; **delete old `/rcon parameter` lines from that file yourself.**
* In RCON mode, failed commands were shown as "(no response)". Errors now say what went wrong.
* After a server restart, the first command failed. The client now reconnects before sending it.
* Commands sent in quick succession could run in the wrong order.
* Closing the game could hang while a command was waiting for its answer.
* Commands too long for RCON made the server drop the connection. They are now refused.

### Changed
* The config file is readable only by its owner (where the file system supports it) and is written
  atomically. Existing configs keep working.
* Requires Fabric Loader 0.19.2 or newer.
