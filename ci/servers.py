"""Download and run real Minecraft servers; shared by boot_test.py and client_test.py.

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

USER_AGENT = "RCON-Client-CI/1.0 (+https://github.com/iFamished/RCON-Client)"
CACHE = Path(".test-cache")
ANSI = re.compile(r"\x1b\[[0-9;?]*[ -/]*[@-~]")

# Characters that version 1.0.0 could not take, on purpose.
RCON_PASSWORD = "ci p@ss!#w0rd"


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
    if platform in ("paper", "folia"):
        build = getJson(f"https://fill.papermc.io/v3/projects/{platform}/versions/{minecraft}/builds/latest")
        url, name = build["downloads"]["server:default"]["url"], build["downloads"]["server:default"]["name"]
    elif platform == "purpur":
        build = getJson(f"https://api.purpurmc.org/v2/purpur/{minecraft}")["builds"]["latest"]
        url, name = f"https://api.purpurmc.org/v2/purpur/{minecraft}/{build}/download", f"purpur-{minecraft}-{build}.jar"
    elif platform == "vanilla":
        url, name = versionJson(minecraft)["downloads"]["server"]["url"], f"vanilla-{minecraft}.jar"
    else:
        raise SystemExit(f"unknown server {platform}")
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
    """A server on localhost with RCON enabled, in a fresh directory."""

    def __init__(self, platform: str, minecraft: str, java: str, workdir: Path, port: int, plugin: Path = None):
        self.port, self.rcon_port = port, port + 1
        shutil.rmtree(workdir, ignore_errors=True)
        workdir.mkdir(parents=True)
        (workdir / "eula.txt").write_text("eula=true\n")
        (workdir / "server.properties").write_text(
            "server-ip=127.0.0.1\nonline-mode=false\nwhite-list=false\nenforce-secure-profile=false\n"
            f"server-port={self.port}\nenable-rcon=true\nrcon.port={self.rcon_port}\nrcon.password={RCON_PASSWORD}\n"
            "level-type=minecraft\\:flat\ngenerate-structures=false\nspawn-monsters=false\nspawn-protection=0\n"
            "view-distance=4\nsimulation-distance=4\nenable-command-block=true\ngamemode=creative\ndifficulty=peaceful\n")
        if plugin:
            (workdir / "plugins").mkdir()
            shutil.copy(plugin, workdir / "plugins" / plugin.name)
        jar = serverJar(platform, minecraft).resolve()
        super().__init__([java, "-Xmx2G", "-jar", str(jar), "nogui"], workdir, workdir / "console.log")
        self.waitFor(r"RCON running on", 300)
        self.waitFor(r"Done \(", 300)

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
