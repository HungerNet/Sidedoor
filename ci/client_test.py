"""Join a real server with a real Minecraft client and use Sidedoor from chat, by keyboard.

    xvfb-run -a -s "-screen 0 1280x720x24" python ci/client_test.py --loader fabric --minecraft 26.3 \\
        --jar build/libs/Sidedoor-<version>.jar --java /path/to/jdk25/bin/java

``--loader fabric|neoforge`` is what the client runs the jar with. ``--server vanilla`` tests RCON
against an unmodified server, ``--server paper`` also tests HungerBridge, which runs there as a
plugin. The client runs in offline mode on localhost.

Needs xdotool, ImageMagick and an X display (Xvfb is enough) and only the Python standard
library. Exit code 0 = pass.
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
NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/neoforge/"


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


def neoForge(minecraft: str, java: str) -> tuple:
    """Installs the newest NeoForge for ``minecraft``: its directory and version JSON."""
    prefix = (minecraft[2:] if minecraft.startswith("1.") else minecraft if minecraft.count(".") == 2 else minecraft + ".0") + "."
    metadata = download(NEOFORGE_MAVEN + "maven-metadata.xml", CACHE / "neoforge.xml").read_text()
    versions = [v for v in re.findall(r"<version>([^<]+)</version>", metadata) if re.fullmatch(re.escape(prefix) + r"\d+(-beta)?", v)]
    version = max(versions, key=lambda v: int(re.sub(r"\D", "", v[len(prefix):])))
    root = (CACHE / "neoforge" / version).resolve()
    profile = root / "versions" / f"neoforge-{version}" / f"neoforge-{version}.json"
    if not (root / "installed").exists():
        installer = download(f"{NEOFORGE_MAVEN}{version}/neoforge-{version}-installer.jar", root / "installer.jar")
        (root / "launcher_profiles.json").write_text('{"profiles":{}}')
        result = subprocess.run([java, "-jar", str(installer), "--installClient", str(root)], cwd=root, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        if result.returncode:
            raise SystemExit(f"FAIL NeoForge installer: {result.stdout[-2000:]}")
        (root / "installed").touch()
    return root, json.loads(profile.read_text())


SHOW_SUGGESTIONS = "net.minecraft.client.gui.components.CommandSuggestions::showSuggestions"


class Client(Process):
    """The game client with the mod, joining the local server on start."""

    def __init__(self, loader: str, minecraft: str, java: str, workdir: Path, port: int, mod: Path):
        self.workdir = workdir
        shutil.rmtree(workdir, ignore_errors=True)
        (workdir / "mods").mkdir(parents=True)
        (workdir / "options.txt").write_text(
            "onboardAccessibility:false\nskipMultiplayerWarning:true\njoinedFirstServer:true\ntutorialStep:none\n"
            "pauseOnLostFocus:false\nrenderDistance:2\nsimulationDistance:5\nmaxFps:30\nnarrator:0\nguiScale:2\n")
        # A console linked to the server that the client joins, which nothing listens on.
        (workdir / "config").mkdir()
        (workdir / "config" / "sidedoor.json").write_text(json.dumps({"servers": [
            {"name": "linked", "type": "rcon", "host": "127.0.0.1", "port": 1, "password": "AAAA", "game_address": f"127.0.0.1:{port}"}]}))
        version = versionJson(minecraft)
        libraries = CACHE / "libraries"
        classpath = {}
        for library in version["libraries"]:
            if allowed(library.get("rules", [])) and "artifact" in library["downloads"]:
                artifact = library["downloads"]["artifact"]
                classpath[re.sub(r":[^:]+(:|$)", r"\1", library["name"].split(":", 1)[1])
                          + library["name"].split(":")[0]] = download(artifact["url"], libraries / artifact["path"])
        shutil.copy(mod, workdir / "mods" / mod.name)
        jvm, game = [], []
        if loader == "fabric":
            loader_version = next(v["loader"]["version"] for v in getJson(f"{FABRIC_META}/{minecraft}") if v["loader"]["stable"])
            profile = getJson(f"{FABRIC_META}/{minecraft}/{loader_version}/profile/json")
            for library in profile["libraries"]:
                group, artifact, _ = library["name"].split(":")
                path = mavenPath(library["name"])
                classpath[artifact + group] = download(library["url"] + path, libraries / path)  # newer ASM wins
            api = fabricApi(minecraft)
            shutil.copy(api, workdir / "mods" / api.name)
            classpath["client"] = download(version["downloads"]["client"]["url"], CACHE / "clients" / f"{minecraft}.jar")
        else:
            root, profile = neoForge(minecraft, java)
            for library in profile["libraries"]:
                group, artifact, *_ = library["name"].split(":")
                classifier = library["name"].split(":")[3] if library["name"].count(":") > 2 else ""
                classpath[artifact + (":" + classifier if classifier else "") + group] = root / "libraries" / library["downloads"]["artifact"]["path"]
            jvm = [a.replace("${library_directory}", str(root / "libraries")).replace("${classpath_separator}", os.pathsep)
                   .replace("${version_name}", profile["id"]) for a in profile["arguments"]["jvm"]]
            game = profile["arguments"]["game"]
        # The UUID an offline-mode server gives this name.
        digest = bytearray(hashlib.md5(f"OfflinePlayer:{PLAYER}".encode()).digest())
        digest[6], digest[8] = digest[6] & 0x0F | 0x30, digest[8] & 0x3F | 0x80
        # Java 25 can record which thread calls a method; Minecraft 1.21.11 runs on Java 21 in these tests.
        self.jcmd = Path(java).with_name("jcmd") if minecraft != "1.21.11" else None
        if self.jcmd:
            jvm.append("-XX:StartFlightRecording:name=threads,settings=none,+jdk.MethodTrace#enabled=true,"
                       f"+jdk.MethodTrace#threshold=0ms,+jdk.MethodTrace#filter={SHOW_SUGGESTIONS}")
        command = [java, "-Xmx2G", *jvm, "-cp", os.pathsep.join(str(p.resolve()) for p in classpath.values()), profile["mainClass"], *game,
                   "--username", PLAYER, "--uuid", str(uuid.UUID(bytes=bytes(digest))), "--accessToken", "0",
                   "--version", minecraft, "--gameDir", ".", "--assetsDir", str(assets(version).resolve()),
                   "--assetIndex", version["assetIndex"]["id"], "--width", "1280", "--height", "720",
                   "--quickPlayMultiplayer", f"127.0.0.1:{port}"]
        # CI has no GPU: render in software. SDL (Minecraft 26.3+) finds no usable GLX visual in Xvfb, but EGL works.
        super().__init__(command, workdir, workdir / "client.log",
                         dict(os.environ, LIBGL_ALWAYS_SOFTWARE="1", SDL_VIDEO_FORCE_EGL="1"))

    def key(self, *keys: str) -> None:
        subprocess.run(["xdotool", "key", *keys], check=True)
        time.sleep(0.3)

    def write(self, text: str) -> None:
        subprocess.run(["xdotool", "type", "--delay", "15", text], check=True)
        time.sleep(0.3)

    def waitUntilReady(self) -> None:
        """Waits until chat takes input. Digits are safe to press while it is not open yet: they only pick an item slot."""
        mark = self.mark()
        for _ in range(30):
            self.type("1")
            time.sleep(1)
            if any(re.search(rf"\[CHAT\].*<{PLAYER}> \S*1$", line) for line in self.since(mark)):
                return
        raise SystemExit("FAIL chat never opened")

    def openChat(self) -> None:
        self.key("t")
        time.sleep(0.7)

    def type(self, text: str) -> int:
        """Enters ``text`` in chat; returns a mark from before."""
        mark = self.mark()
        self.openChat()
        self.write(text)
        self.key("Return")
        return mark

    def complete(self, typed: str, expect: str) -> None:
        """Types ``typed``, takes the proposal with Tab, and waits for the command that is run."""
        mark = self.mark()
        self.openChat()
        self.write(typed)
        time.sleep(1.5)  # the server is asked for proposals
        self.key("Tab")
        self.key("Return")
        self.waitFor(rf"\[CHAT\].*> {expect}$", 15, mark)
        check(True, f"Tab completes {typed!r} to {expect!r}")

    def chat(self, text: str, expect: str) -> str:
        """Enters ``text`` and waits for a chat line that matches ``expect``."""
        return self.waitFor(rf"\[CHAT\].*{expect}", 30, self.type(text))

    def checkSuggestionThread(self) -> None:
        """Suggestions must be shown on the render thread: elsewhere, drawing a new character crashes the game, but not every time."""
        if not self.jcmd:
            return
        recording = (self.workdir / "threads.jfr").resolve()
        subprocess.run([self.jcmd, str(self.process.pid), "JFR.dump", "name=threads", f"filename={recording}"], check=True, stdout=subprocess.DEVNULL)
        events = json.loads(subprocess.run([self.jcmd.with_name("jfr"), "print", "--json", "--events", "jdk.MethodTrace", str(recording)],
                                           check=True, stdout=subprocess.PIPE).stdout)["recording"]["events"]
        threads = {event["values"]["eventThread"]["javaName"] for event in events}
        # The render thread is the one the game starts on; the recording knows it by its first name.
        check(threads == {"main"}, f"suggestions are shown on the render thread only ({len(events)} times, on {sorted(threads)})")

    def screenshot(self, name: str) -> Path:
        path = self.workdir / f"{name}.png"
        subprocess.run(["import", "-window", "root", str(path)], check=True)
        return path

    def indicator(self) -> str:
        """The color of the mode indicator's dot (guiScale 2), as "r,g,b"."""
        time.sleep(0.5)
        pixel = subprocess.run(["convert", str(self.screenshot("indicator")), "-crop", "1x1+14+670", "-depth", "8", "rgb:-"],
                               check=True, stdout=subprocess.PIPE).stdout
        return ",".join(str(value) for value in pixel)


GREEN = "85,255,85"


def consoleModeTest(client: Client, server: Server, name: str, runs: str) -> None:
    """The same for each connection type. ``runs``: how the server logs its "say" command."""
    marker = uuid.uuid4().hex[:8]
    said = rf"<{PLAYER}> "

    line = client.chat("/sd list", rf"\[{name}\] There are 1 ")
    check(True, f"/sd <command>: {line}")
    client.complete("/sd whitel", "whitelist")
    client.complete("/sd whitelist rel", "whitelist reload")
    check(client.indicator() != GREEN, "no indicator in normal mode")

    client.chat("/sd", rf"\[Sidedoor\] Chat now goes to the console of {name}")
    check(client.indicator() == GREEN, "the indicator shows console mode")
    start = server.mark()
    client.chat(f"say bridge-{marker}", rf"\[{name}\] > say bridge-{marker}")
    server.waitFor(rf"{runs} bridge-{marker}", 15, start)
    check(True, "console mode: chat runs as a command")
    client.complete(f"execute as {PLAYER} run gamemode crea", f"execute as {PLAYER} run gamemode creative")
    client.complete(f"gamemode creative {PLAYER[:3]}", f"gamemode creative {PLAYER}")

    client.type(f"/ac list {marker}")
    server.waitFor(rf"{said}list {marker}", 15, start)
    check(not any(f"] > list {marker}" in line for line in client.lines), "console mode: /ac <message> is sent as chat, not to the console")

    client.chat("/ac", r"\[Sidedoor\] Chat is back to normal")
    client.type(f"plain-{marker}")
    server.waitFor(rf"{said}plain-{marker}", 15, start)
    leaked = [line for line in server.since(start) if re.search(rf"{said}(say|gamemode|execute) ", line)]
    check(not leaked, f"normal mode: chat is chat again; commands never were ({leaked})")

    for expect in (f"Chat now goes to the console of {name}", "Chat is back to normal"):
        mark = client.mark()
        client.key("F8")
        client.waitFor(rf"\[CHAT\].*{expect}", 10, mark)
    check(True, "F8 switches console mode on and off")
    client.chat("/sd shortcut add players list", r"/sd run players now runs: list")
    client.chat("/sd run players", rf"\[{name}\] There are 1 ")
    check(True, "a shortcut runs its command")


def consoleWindowTest(client: Client, server: Server, open, runs: str, name: str) -> None:
    """``open``: opens the window."""
    marker = uuid.uuid4().hex[:8]
    open()
    time.sleep(2)
    for text, keys in ((f"say window-{marker}", ["Return"]), ("", ["Up", "Return"])):
        start = server.mark()
        if text:
            client.write(text)
            time.sleep(0.5)
        for key in keys:
            client.key(key)
            time.sleep(0.2)
        server.waitFor(rf"{runs} window-{marker}", 15, start)
    start = server.mark()
    client.write(f"execute as {PLAYER[:3]}")
    time.sleep(1.5)
    client.screenshot(name)
    client.key("Tab")
    time.sleep(0.5)
    client.write(f" run say tab-{marker}")
    time.sleep(0.5)
    client.key("Return")
    server.waitFor(rf"\] tab-{marker}", 15, start)
    time.sleep(0.5)
    client.screenshot(name + "-ran")
    client.key("F9")
    time.sleep(1)
    client.chat("/sd list", r"There are 1 ")
    check(True, "the console window runs commands, repeats them with Up, completes them with Tab and closes with F9")


def hungerBridgeTest(client: Client, server: Server) -> None:
    link = server.pickupLink()
    client.chat(f"/sd server add bridge hungerbridge {link}", r"\[Sidedoor\] Connected to bridge")
    check(True, "HungerBridge: a pickup link adds the server")
    consoleModeTest(client, server, "bridge", r"\[(Not Secure\] \[)?\S+\]")

    marker = uuid.uuid4().hex[:8]
    client.chat("/sd server console", r"\[bridge\] Live console on")
    mark = client.mark()
    server.send(f"say live-{marker}")
    client.waitFor(rf"\[CHAT\] \[bridge\] \[.*live-{marker}", 15, mark)
    check(True, "the live console appears in chat")
    client.chat("/sd server console", r"\[Sidedoor\] Live console off")
    consoleWindowTest(client, server, lambda: client.type("/sd console"), r"\[(Not Secure\] \[)?\S+\]", "window-live")

    history = (client.workdir / "command_history.txt").read_text()
    check("/sd list" in history and "passkey" not in history, "command_history.txt has the commands but not the pickup link")


def test(client: Client, server: Server, hunger_bridge: bool) -> None:
    client.waitFor(r"\[CHAT\].*Console commands now go to linked", 5)
    client.chat("/sd server remove linked", r"\[Sidedoor\] Removed linked")
    check(True, "joining a Minecraft server picks the console linked to it")
    client.chat("/sd server", r"Status: No server selected")
    client.chat(f"/sd server add survival rcon 127.0.0.1 {server.rcon_port} {RCON_PASSWORD}", r"\[Sidedoor\] Connected to survival")
    check(True, "RCON: connects with a password containing spaces and symbols")
    consoleModeTest(client, server, "survival", r"\[Rcon\]")
    consoleWindowTest(client, server, lambda: client.key("F9"), r"\[Rcon\]", "window")
    history = (client.workdir / "command_history.txt").read_text()
    check("/sd list" in history and RCON_PASSWORD not in history, "command_history.txt has the commands but not the password")
    if hunger_bridge:
        hungerBridgeTest(client, server)
        client.chat("/sd server use survival", r"\[Sidedoor\] Connected to survival")
        client.chat("/sd seed", r"\[survival\] Seed: ")
        check(True, "/sd server use switches between saved servers")
        for command in ("/sd on all list", "/sd on bridge,survival list", "/sd run players all"):
            mark = client.type(command)
            for name in ("survival", "bridge"):
                client.waitFor(rf"\[CHAT\].*\[{name}\] There are 1 ", 15, mark)
        check(True, "a command and a shortcut run on several servers at once")
    client.complete("/sd on survival whitel", "whitelist")
    client.chat("/sd server link survival", r"Joining 127\.0\.0\.1(:\d+)? now picks survival")
    client.checkSuggestionThread()
    config = (client.workdir / "config" / "sidedoor.json").read_text()
    check('"survival"' in config and RCON_PASSWORD not in config, "the config does not show the password")

    client.type("/sd settings")
    time.sleep(1.5)
    client.screenshot("settings")
    client.key("Escape")
    client.chat("/sd server list", r"> survival - RCON, 127\.0\.0\.1")
    check(True, "the settings screen opens and closes")


# NeoForge 26.1.2.130 adds its network filters from two threads at once. When they collide, it drops the
# connection while joining, with or without this mod. Nothing else gets a second try.
NEOFORGE_RACE = "Duplicate handler name: neoforge:"


def join(server: Server, start) -> Client:
    """Starts the client and waits until the player is on the server."""
    for attempt in (1, 2, 3):
        mark = server.mark()
        client = start()
        try:
            server.waitFor(rf"{PLAYER} (joined the game|.*lost connection)", 300, mark)
            server.waitFor(rf"{PLAYER} joined the game", 5, mark)
            return client
        except SystemExit:
            race = any(NEOFORGE_RACE in line for line in client.lines)
            if not race or attempt == 3:
                print("Client log:", *client.lines[-120:], sep="\n", flush=True)  # says why
                client.screenshot("end")
            client.kill()
            if not race or attempt == 3:
                raise
            print(f"NOTE NeoForge dropped the connection by itself ({NEOFORGE_RACE}...), joining again", flush=True)
    raise AssertionError


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--loader", required=True, choices=["fabric", "neoforge"])
    parser.add_argument("--server", default="vanilla", choices=["vanilla", "paper"])
    parser.add_argument("--minecraft", required=True)
    parser.add_argument("--jar", required=True, type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--workdir", type=Path, default=Path("."), help="gets test-server/ and test-client/")
    parser.add_argument("--port", type=int, default=25565, help="game port; RCON and HungerBridge use the next two")
    args = parser.parse_args()

    server = client = None
    try:
        server = Server(args.server, args.minecraft, args.java, args.workdir / "test-server", args.port)
        client = join(server, lambda: Client(args.loader, args.minecraft, args.java, args.workdir / "test-client", args.port, args.jar))
        time.sleep(3)  # the loading screen closes shortly after
        client.waitUntilReady()
        test(client, server, args.server == "paper")
        if client.process.poll() is not None:
            raise SystemExit("FAIL the client exited")
    finally:
        if client:
            client.screenshot("end")
            client.kill()
        if server:
            server.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
