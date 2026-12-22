"""Boot a real Paper, Purpur or Folia server with the universal jar and use it from the console.

    python ci/boot_test.py --server paper --minecraft 26.3 --jar build/libs/RCON-Client-<version>.jar \
        --java /path/to/jdk25/bin/java

The server's own RCON port is the RCON server the plugin connects to. Exit code 0 = pass.
Chat mode needs a player and is covered by client_test.py.
"""

from __future__ import annotations

import argparse
import sys
import time
import uuid
from pathlib import Path

from servers import RCON_PASSWORD, Server, check


def test(server: Server, folia: bool) -> None:
    def console(command: str, expect: str) -> str:
        mark = server.mark()
        server.send(command)
        return server.waitFor(expect, 30, mark)

    console("rcon", r"Status: Not configured")
    console("rc list", r"\[RCON\] Not configured")
    check(True, "commands are registered; nothing is configured yet")

    console("rcon parameter 127.0.0.1 99999 x", r"\[RCON\] Usage")
    console(f"rcon parameter 127.0.0.1 {server.rcon_port} wrong", r"\[RCON\] Connection failed: Wrong RCON password")
    console(f"rcon parameter 127.0.0.1 {server.rcon_port} {RCON_PASSWORD}", r"\[RCON\] Connected and authenticated")
    console("rcon", rf"Status: Connected to 127\.0\.0\.1:{server.rcon_port}")
    check(True, "connects with a password containing spaces and symbols, refuses a wrong one")

    line = console("rc list", r"\[RCON\] There are 0")
    check(True, f"runs a command: {line}")

    # A response of more than 4096 characters arrives in several packets.
    if folia:  # has no /data; lists all commands instead, ending with the last one
        line = console("rc minecraft:help", r"\[RCON\] /")
        check(len(line) > 4200 and "/whitelist" in line[4096:], f"receives a split response completely ({len(line)} characters)")
    else:
        storage = f"ci:{uuid.uuid4().hex[:8]}"
        console(f'rc data merge storage {storage} {{a:"{"x" * 1300}"}}', r"\[RCON\] Modified storage")
        for key in "bcd":
            console(f"rc data modify storage {storage} {key} set from storage {storage} a", r"\[RCON\] Modified storage")
        line = console(f"rc data get storage {storage}", r"\[RCON\] Storage ci:")
        check(line.count("x") >= 4 * 1300, f"receives a split response completely ({len(line)} characters)")
    console("rc list", r"\[RCON\] There are 0")
    check(True, "the next response still belongs to the next command")


def testCommandBlock(server: Server) -> None:
    """A command block passes the permission check, but must not control the RCON server."""
    for command in ("forceload add 0 0",
                    'setblock 0 100 0 minecraft:command_block{Command:"rc list"}',
                    "setblock 0 101 0 minecraft:redstone_block"):
        mark = server.mark()
        server.send(command)
        server.waitFor(r"force loaded|Changed the block", 30, mark)
    time.sleep(1)
    mark = server.mark()
    server.send("data get block 0 100 0 LastOutput")
    output = server.waitFor(r"has the following block data|Found no elements", 15, mark)
    check("Only players and the console can use /rc" in output, "command blocks cannot use /rc")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--server", required=True, choices=["paper", "purpur", "folia"])
    parser.add_argument("--minecraft", required=True)
    parser.add_argument("--jar", required=True, type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--workdir", type=Path, default=Path("test-server"))
    parser.add_argument("--port", type=int, default=25565, help="game port; RCON uses the next one")
    args = parser.parse_args()

    server = Server(args.server, args.minecraft, args.java, args.workdir, args.port, plugin=args.jar)
    try:
        test(server, args.server == "folia")
        if args.server != "folia":  # Folia has no command blocks
            testCommandBlock(server)
        errors = [line for line in server.lines if "com.ifamishedx" in line]
        check(not errors, f"no exceptions from the plugin ({errors[:3]})")
    finally:
        server.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
