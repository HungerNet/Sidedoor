"""Join a real server with a real Minecraft client and use RCON Client from chat, by keyboard.

    xvfb-run -a -s "-screen 0 1280x720x24" python ci/client_test.py --minecraft 26.3 \
        --jar build/libs/RCON-Client-<version>.jar --java /path/to/jdk25/bin/java

``--server vanilla`` (default) tests the Fabric mod: the client runs the jar, the server is
unmodified. ``--server paper|purpur|folia`` tests the plugin's chat mode: the server runs the
jar, the client has no mod. The client runs in offline mode on localhost.

Needs xdotool and an X display (Xvfb is enough) and only the Python standard library. Exit
code 0 = pass.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.parse
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from servers import CACHE, RCON_PASSWORD, Process, Server, check, download, getJson, versionJson

PLAYER = "CiPlayer"
FABRIC_META = "https://meta.fabricmc.net/v2/versions/loader"
FABRIC_MAVEN = "https://maven.fabricmc.net/"


def allowed(rules: list) -> bool:
    result = not rules
    for rule in rules:
        if "features" not in rule and rule.get("os", {}).get("name", "linux") == "linux" and "arch" not in rule.get("os", {}):
            result = rule["action"] == "allow"
    return result


def mavenPath(name: str) -> str:
    group, artifact, version, *classifier = name.split(":")
    return f"{group.replace('.', '/')}/{artifact}/{version}/{'-'.join([artifact, version, *classifier])}.jar"


def assets(version: dict) -> Path:
    """The asset index and every asset except the sounds (hundreds of MB; the client only warns)."""
    root = CACHE / "assets"
    index = download(version["assetIndex"]["url"], root / "indexes" / f"{version['assetIndex']['id']}.json")
    hashes = {o["hash"] for name, o in json.loads(index.read_text())["objects"].items()
              if not name.startswith("minecraft/sounds/")}
    with ThreadPoolExecutor(16) as pool:
        list(pool.map(lambda h: download(f"https://resources.download.minecraft.net/{h[:2]}/{h}",
                                         root / "objects" / h[:2] / h), hashes))
    return root


def fabricApi(minecraft: str) -> Path:
    base = FABRIC_MAVEN + "net/fabricmc/fabric-api/fabric-api/"
    metadata = download(base + "maven-metadata.xml", CACHE / "fabric-api.xml").read_text()
    version = re.findall(rf"<version>([^<]+\+{re.escape(minecraft)})</version>", metadata)[-1]
    name = f"fabric-api-{version}.jar"
    return download(f"{base}{urllib.parse.quote(version)}/{urllib.parse.quote(name)}", CACHE / "mods" / name)


class Client(Process):
    """The game client, joining the local server on start."""

    def __init__(self, minecraft: str, java: str, workdir: Path, port: int, mod: Path = None):
        self.workdir = workdir
        shutil.rmtree(workdir, ignore_errors=True)
        (workdir / "mods").mkdir(parents=True)
        (workdir / "options.txt").write_text(
            "onboardAccessibility:false\nskipMultiplayerWarning:true\njoinedFirstServer:true\ntutorialStep:none\n"
            "pauseOnLostFocus:false\nrenderDistance:2\nsimulationDistance:5\nmaxFps:30\nnarrator:0\n")
        version = versionJson(minecraft)
        libraries = CACHE / "libraries"
        classpath = {}
        for library in version["libraries"]:
            if allowed(library.get("rules", [])) and "artifact" in library["downloads"]:
                artifact = library["downloads"]["artifact"]
                classpath[re.sub(r":[^:]+(:|$)", r"\1", library["name"].split(":", 1)[1])
                          + library["name"].split(":")[0]] = download(artifact["url"], libraries / artifact["path"])
        main = version["mainClass"]
        if mod:
            loader = next(v["loader"]["version"] for v in getJson(f"{FABRIC_META}/{minecraft}") if v["loader"]["stable"])
            profile = getJson(f"{FABRIC_META}/{minecraft}/{loader}/profile/json")
            main = profile["mainClass"]
            for library in profile["libraries"]:
                group, artifact, _ = library["name"].split(":")
                path = mavenPath(library["name"])
                classpath[artifact + group] = download(library["url"] + path, libraries / path)  # newer ASM wins
            for jar in (mod, fabricApi(minecraft)):
                shutil.copy(jar, workdir / "mods" / jar.name)
        classpath["client"] = download(version["downloads"]["client"]["url"], CACHE / "clients" / f"{minecraft}.jar")
        # The UUID an offline-mode server gives this name.
        digest = bytearray(hashlib.md5(f"OfflinePlayer:{PLAYER}".encode()).digest())
        digest[6], digest[8] = digest[6] & 0x0F | 0x30, digest[8] & 0x3F | 0x80
        command = [java, "-Xmx2G", "-cp", os.pathsep.join(str(p.resolve()) for p in classpath.values()), main,
                   "--username", PLAYER, "--uuid", str(uuid.UUID(bytes=bytes(digest))), "--accessToken", "0",
                   "--version", minecraft, "--gameDir", ".", "--assetsDir", str(assets(version).resolve()),
                   "--assetIndex", version["assetIndex"]["id"], "--width", "1280", "--height", "720",
                   "--quickPlayMultiplayer", f"127.0.0.1:{port}"]
        # CI has no GPU: render in software. SDL (Minecraft 26.3+) finds no usable GLX visual in Xvfb, but EGL works.
        super().__init__(command, workdir, workdir / "client.log", 
                         dict(os.environ, LIBGL_ALWAYS_SOFTWARE="1", SDL_VIDEO_FORCE_EGL="1"))

    def type(self, text: str) -> int:
        """Enters ``text`` in chat; returns a mark from before."""
        mark = self.mark()
        subprocess.run(["xdotool", "key", "t"], check=True)
        time.sleep(0.7)
        subprocess.run(["xdotool", "type", "--delay", "15", text], check=True)
        time.sleep(0.3)
        subprocess.run(["xdotool", "key", "Return"], check=True)
        time.sleep(0.3)
        return mark

    def chat(self, text: str, expect: str) -> str:
        """Enters ``text`` and waits for a chat line that matches ``expect``."""
        return self.waitFor(rf"\[CHAT\].*{expect}", 30, self.type(text))

    def screenshot(self) -> None:
        if shutil.which("import"):
            subprocess.run(["import", "-window", "root", str(self.workdir / "screen.png")], check=False)


def chatModeTest(client: Client, server: Server) -> None:
    """The same for the mod and the plugin: chat becomes RCON commands and back."""
    marker = uuid.uuid4().hex[:8]
    said = rf"<{PLAYER}> "

    line = client.chat("/rc list", r"\[RCON\] There are 1 ")
    check(True, f"/rc <command>: {line}")

    client.chat("/rc", r"\[RCON\] Chat redirected")
    start = server.mark()
    client.chat(f"say rcon-{marker}", rf"\[RCON\] > say rcon-{marker}")
    server.waitFor(rf"\[Rcon\] rcon-{marker}", 15, start)
    check(True, "RCON mode: chat runs as a command")

    client.type(f"/ac list {marker}")
    server.waitFor(rf"{said}list {marker}", 15, start)
    check(not any(f"[RCON] > list {marker}" in line for line in client.lines), "RCON mode: /ac <message> is sent as chat, not to RCON")

    client.chat("/ac", r"\[RCON\] Chat returned to normal")
    client.type(f"plain-{marker}")
    server.waitFor(rf"{said}plain-{marker}", 15, start)
    leaked = [line for line in server.since(start) if re.search(rf"{said}say rcon-", line)]
    check(not leaked, f"normal mode: chat is chat again; RCON commands never were ({leaked})")


def modTest(client: Client, server: Server) -> None:
    client.chat("/rcon", r"Status: Not configured")
    client.chat(f"/rcon parameter 127.0.0.1 {server.rcon_port} {RCON_PASSWORD}", r"\[RCON\] Connected and authenticated")
    check(True, "connects with a password containing spaces and symbols")
    chatModeTest(client, server)
    history = (client.workdir / "command_history.txt").read_text()
    check("/rc list" in history and RCON_PASSWORD not in history, "command_history.txt has the commands but not the password")
    config = (client.workdir / "config" / "rconclient.properties").read_text()
    check("password=" in config and RCON_PASSWORD not in config, "the config does not show the password")


def pluginTest(client: Client, server: Server) -> None:
    client.type("/rc list")
    time.sleep(2)
    check(not any("[RCON] >" in line for line in client.lines), "players without permission cannot use /rc")
    server.send(f"op {PLAYER}")
    server.waitFor(r"Made .* a server operator", 15)
    server.send(f"rcon parameter 127.0.0.1 {server.rcon_port} {RCON_PASSWORD}")
    server.waitFor(r"\[RCON\] Connected and authenticated", 15)
    client.chat("/rcon parameter 127.0.0.1 1 secret", r"\[RCON\] Use /rcon parameter in the server console")
    check(True, "players cannot enter the password in game")
    chatModeTest(client, server)

    client.chat("/rc", r"\[RCON\] Chat redirected")
    server.send(f"deop {PLAYER}")
    server.waitFor(r"Made .* no longer a server operator", 15)
    marker = uuid.uuid4().hex[:8]
    client.chat(f"say {marker}", r"\[RCON\] You may no longer use RCON")
    check(not any(marker in line for line in server.lines), "losing the permission ends RCON mode without leaking the command")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--server", default="vanilla", choices=["vanilla", "paper", "purpur", "folia"])
    parser.add_argument("--minecraft", required=True)
    parser.add_argument("--jar", required=True, type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--workdir", type=Path, default=Path("."), help="gets test-server/ and test-client/")
    parser.add_argument("--port", type=int, default=25565, help="game port; RCON uses the next one")
    args = parser.parse_args()
    mod = args.server == "vanilla"

    server = client = None
    try:
        server = Server(args.server, args.minecraft, args.java, args.workdir / "test-server", args.port,
                        plugin=None if mod else args.jar)
        client = Client(args.minecraft, args.java, args.workdir / "test-client", args.port,
                        mod=args.jar if mod else None)
        server.waitFor(rf"{PLAYER} joined the game", 300)
        time.sleep(5)  # the loading screen closes shortly after
        (modTest if mod else pluginTest)(client, server)
        if client.process.poll() is not None:
            raise SystemExit("FAIL the client exited")
    finally:
        if client:
            client.screenshot()
            client.kill()
        if server:
            server.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
