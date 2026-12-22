"""Download and run real Minecraft servers; used by client_test.py.

Standard library only. Downloads are kept in ``.test-cache/``.
"""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import threading
import time
import urllib.request
from pathlib import Path

USER_AGENT = "Backchannel-CI/1.0 (+https://github.com/iFamished/RCON-Client)"
CACHE = Path(".test-cache")
ANSI = re.compile(r"\x1b\[[0-9;?]*[ -/]*[@-~]")

# Characters that RCON Client 1.0.0 could not take, on purpose.
RCON_PASSWORD = "ci p@ss!#w0rd"

HUNGERBRIDGE = "5-alpha.4"


def getJson(url: str):
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def download(url: str, target: Path) -> Path:
    if not target.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        partial = target.with_name(target.name + ".part")
        request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(request, timeout=300) as response, open(partial, "wb") as out:
            shutil.copyfileobj(response, out)
        partial.rename(target)
    return target


def versionJson(minecraft: str) -> dict:
    manifest = getJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    return getJson(next(v["url"] for v in manifest["versions"] if v["id"] == minecraft))


def serverJar(platform: str, minecraft: str) -> Path:
    if platform == "paper":
        build = getJson(f"https://fill.papermc.io/v3/projects/paper/versions/{minecraft}/builds/latest")
        url, name = build["downloads"]["server:default"]["url"], build["downloads"]["server:default"]["name"]
    else:
        url, name = versionJson(minecraft)["downloads"]["server"]["url"], f"vanilla-{minecraft}.jar"
    return download(url, CACHE / "servers" / name)


class Process:
    """A process whose output is mirrored to a file and kept in memory."""

    def __init__(self, command: list, workdir: Path, log: Path, env: dict = None):
        self.lines: list = []
        self.log = open(log, "w", encoding="utf-8")
        self.process = subprocess.Popen(command, cwd=workdir, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace", bufsize=1)
        threading.Thread(target=self._pump, daemon=True).start()

    def _pump(self) -> None:
        for line in self.process.stdout:
            clean = ANSI.sub("", line.rstrip("\n"))
            self.lines.append(clean)
            if not self.log.closed:
                self.log.write(clean + "\n")
                self.log.flush()

    def mark(self) -> int:
        return len(self.lines)

    def since(self, mark: int) -> list:
        return self.lines[mark:]

    def waitFor(self, pattern: str, timeout: float, mark: int = 0) -> str:
        """The first line since ``mark`` that matches; ends the test if there is none in time."""
        regex = re.compile(pattern)
        deadline = time.monotonic() + timeout
        while True:
            exited = self.process.poll() is not None
            for line in self.lines[mark:]:
                if regex.search(line):
                    return line
            if exited or time.monotonic() > deadline:
                print("\n".join(self.lines[-40:]), flush=True)
                raise SystemExit(f"FAIL {'process exited' if exited else f'timed out after {timeout}s'} waiting for {pattern!r}")
            time.sleep(0.1)

    def kill(self) -> None:
        if self.process.poll() is None:
            self.process.kill()
            self.process.wait()
        self.log.close()


class Server(Process):
    """A server on localhost with RCON, in a fresh directory. ``paper`` also runs HungerBridge."""

    def __init__(self, platform: str, minecraft: str, java: str, workdir: Path, port: int):
        self.port, self.rcon_port, self.bridge_port = port, port + 1, port + 2
        shutil.rmtree(workdir, ignore_errors=True)
        workdir.mkdir(parents=True)
        (workdir / "eula.txt").write_text("eula=true\n")
        (workdir / "server.properties").write_text(
            "server-ip=127.0.0.1\nonline-mode=false\nwhite-list=false\nenforce-secure-profile=false\n"
            f"server-port={self.port}\nenable-rcon=true\nrcon.port={self.rcon_port}\nrcon.password={RCON_PASSWORD}\n"
            "level-type=minecraft\\:flat\ngenerate-structures=false\nspawn-monsters=false\nspawn-protection=0\n"
            "view-distance=4\nsimulation-distance=4\nenable-command-block=true\ngamemode=creative\ndifficulty=peaceful\n")
        if platform == "paper":
            plugin = download(f"https://github.com/HungerNet/HungerBridge/releases/download/v{HUNGERBRIDGE}/HungerBridge-{HUNGERBRIDGE}.jar",
                              CACHE / "mods" / f"HungerBridge-{HUNGERBRIDGE}.jar")
            (workdir / "plugins" / "HungerBridge").mkdir(parents=True)
            shutil.copy(plugin, workdir / "plugins" / plugin.name)
            (workdir / "plugins" / "HungerBridge" / "policies.yaml").write_text(
                'policies:\n  - id: console\n    default-expiry: 0\n    permissions: ["server.run", "server.stream", "players.list"]\n')
            (workdir / "plugins" / "HungerBridge" / "config.yaml").write_text(f"port: {self.bridge_port}\nbind-address: 127.0.0.1\n")
        jar = serverJar(platform, minecraft).resolve()
        super().__init__([java, "-Xmx1536M", "-jar", str(jar), "nogui"], workdir, workdir / "console.log")
        self.waitFor(r"RCON running on", 300)
        self.waitFor(r"Done \(", 300)

    def pickupLink(self) -> str:
        """Creates a HungerBridge token and returns the link a player would paste."""
        mark = self.mark()
        self.send("hb token create ci console")
        path = re.search(r"/pickup/\S+\?passkey=\w+", self.waitFor(r"/pickup/\S+\?passkey=\w+", 20, mark)).group(0)
        return f"http://127.0.0.1:{self.bridge_port}{path}"

    def send(self, command: str) -> None:
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def stop(self) -> None:
        if self.process.poll() is None:
            self.send("stop")
            try:
                self.process.wait(60)
            except subprocess.TimeoutExpired:
                pass
        self.kill()


def check(condition: bool, message: str) -> None:
    print(("PASS " if condition else "FAIL ") + message, flush=True)
    if not condition:
        raise SystemExit(1)
