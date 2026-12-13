# /// script
# requires-python = ">=3.11"
# dependencies = ["filelock>=3.18,<4", "psutil==7.2.2"]
# ///
"""Run Golem in a desktop login without systemd, X11 tools or shell utilities."""

import argparse
import hashlib
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import sys
import time
import urllib.request
import webbrowser
from pathlib import Path

import psutil
from filelock import FileLock, Timeout

ROOT = Path(__file__).resolve().parents[1]
RUN = Path(os.getenv("MCA_RUN", ROOT / "run")).resolve()
SERVER = RUN / "server"
CLIENT = RUN / "client"
MOD = "minecraft-agent-mod.jar"
WIN = os.name == "nt"
JAVA = "java.exe" if WIN else "java"
UV = shutil.which("uv") or "uv"
LOCAL = urllib.request.build_opener(urllib.request.ProxyHandler({}))
sys.path.insert(0, str(ROOT / "agent"))
from mca_agent.rcon import Rcon


def versions():
    # The Linux launcher owns the same simple KEY=value pins and name|url|sha rows.
    pins, mods = {}, []
    for raw in (ROOT / "server/versions.env").read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if line.startswith('"'):
            mods.append(line.strip('"').split("|"))
        elif "=" in line and not line.startswith(("#", "MODS=")):
            key, value = line.split("=", 1)
            pins[key] = value.strip('"')
    return pins, mods


PINS, MODS = versions()
MC = PINS["MC_VERSION"]


def view_address(value):
    if value == "off":
        return value
    match = re.fullmatch(r"(?:127\.0\.0\.1|localhost):([1-9][0-9]{0,4})", value)
    if not match or int(match[1]) > 65535:
        raise ValueError("The viewer is local only. Use 127.0.0.1:8101 or off.")
    return "127.0.0.1:" + match[1]


def read(path):
    return path.read_text(encoding="utf-8").strip() if path.is_file() else ""


def accepted():
    return "eula=true" in read(SERVER / "eula.txt").splitlines()


def installed():
    return accepted() and all(
        p.is_file()
        for p in (
            SERVER / "fabric-server-launch.jar",
            SERVER / "server.properties",
            SERVER / "mods" / MOD,
            CLIENT / "mods" / MOD,
            RUN / "rcon-password",
        )
    )


def java_home():
    # Prefer an existing JDK. Otherwise use a user-local Temurin cache.
    candidates = [RUN / "jdk25"]
    if os.getenv("JAVA_HOME"):
        candidates.append(Path(os.environ["JAVA_HOME"]))
    javac = shutil.which("javac")
    # On a stock Mac this is a stub that opens a system installation dialog.
    if javac and not (sys.platform == "darwin" and javac == "/usr/bin/javac"):
        candidates.append(Path(javac).resolve().parents[1])
    for home in candidates:
        compiler = home / ("bin/javac.exe" if WIN else "bin/javac")
        if compiler.is_file():
            result = subprocess.run([compiler, "-version"], capture_output=True, text=True, check=False)
            if re.search(r"javac (?:2[5-9]|[3-9]\d)\b", result.stdout):
                return home.resolve()
    print("Getting JDK 25 for this user…", flush=True)
    command = [UV, "tool", "run", "--from", "cjdk==0.5.0", "cjdk", "-j", "temurin:25", "java-home"]
    return Path(subprocess.check_output(command, text=True).strip())


def fetch(directory, name, url, expected):
    path = directory / name

    def matches(file):
        with file.open("rb") as source:
            return hashlib.file_digest(source, "sha256").hexdigest() == expected

    if path.is_file() and matches(path):
        return
    print(f"Downloading {name}", flush=True)
    tmp = path.with_suffix(".part")
    try:
        with urllib.request.urlopen(url, timeout=90) as source, tmp.open("wb") as target:
            shutil.copyfileobj(source, target)
        if not matches(tmp):
            raise ValueError(f"Checksum mismatch for {name}")
        tmp.replace(path)
    finally:
        tmp.unlink(missing_ok=True)


def build(home):
    # Invoke the checked-in Gradle wrapper JAR directly, including on Windows.
    command = [
        home / "bin" / JAVA,
        "-classpath",
        "gradle/wrapper/gradle-wrapper.jar",
        "org.gradle.wrapper.GradleWrapperMain",
        "--no-daemon",
        "-q",
        "build",
    ]
    subprocess.run(command, cwd=ROOT / "mod", env=dict(os.environ, JAVA_HOME=str(home)), check=True)
    for directory in (SERVER, CLIENT, *(RUN / "bodies").glob("*/game")):
        (directory / "mods").mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / "mod/build/libs" / MOD, directory / "mods" / MOD)


def configure_server():
    password = RUN / "rcon-password"
    if not password.exists():
        password.touch(mode=0o600, exist_ok=False)
        password.write_text(secrets.token_hex(18), encoding="ascii")
    config = SERVER / "server.properties"
    lines = read(config if config.exists() else ROOT / "server/server.properties").splitlines()
    forced = {
        "server-ip": "127.0.0.1",
        "online-mode": "false",
        "enable-rcon": "true",
        "rcon.port": "25575",
        "rcon.password": read(password),
        "server-port": "25565",
    }
    lines = [line for line in lines if line.split("=", 1)[0].strip() not in forced]
    lines.extend(f"{key}={value}" for key, value in forced.items())
    config.write_text("\n".join(lines) + "\n", encoding="utf-8")
    web = SERVER / "config/bluemap/webserver.conf"
    web.parent.mkdir(parents=True, exist_ok=True)
    body = re.sub(r"(?m)^[ \t]*ip[ \t]*[:=].*$", "", read(web))
    web.write_text(body.rstrip() + '\nip: "127.0.0.1"\n', encoding="utf-8")


def portable():
    return [
        UV,
        "tool",
        "run",
        "--quiet",
        "portablemc==" + PINS["PORTABLEMC_VERSION"],
        "--main-dir",
        str(CLIENT),
        "start",
        f"fabric:{MC}:{PINS['FABRIC_LOADER']}",
    ]


def prepare_game(game):
    (game / "mods").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(SERVER / "mods/fabric-api.jar", game / "mods/fabric-api.jar")
    if not (game / "options.txt").exists():
        shutil.copyfile(ROOT / "server/client-options.txt", game / "options.txt")


def setup(home, name, accept):
    (SERVER / "mods").mkdir(parents=True, exist_ok=True)
    if accept:
        (SERVER / "eula.txt").write_text("eula=true\n", encoding="ascii")
    fetch(SERVER, "fabric-server-launch.jar", PINS["SERVER_JAR_URL"], PINS["SERVER_JAR_SHA256"])
    for mod in MODS:
        fetch(SERVER / "mods", *mod)
    configure_server()
    prepare_game(CLIENT)
    print(f"Installing Minecraft {MC}…", flush=True)
    subprocess.run([*portable(), "--dry", "-u", name], check=True, stdout=subprocess.DEVNULL)
    build(home)


def process(directory, role):
    """A reused PID or an old file from another boot must never authorize a stop."""
    try:
        pid, created = json.loads(read(directory / (role + ".pid")))
        p = psutil.Process(pid)
        if p.create_time() == created and p.status() != psutil.STATUS_ZOMBIE:
            return p
    except (psutil.NoSuchProcess, ValueError, TypeError):
        pass
    return None


def launch(directory, role, command, cwd, env):
    if process(directory, role):
        return
    print(f"Starting {role}…", flush=True)
    options = (
        {"creationflags": subprocess.DETACHED_PROCESS | subprocess.CREATE_NEW_PROCESS_GROUP}
        if WIN
        else {"start_new_session": True}
    )
    with (directory / (role + ".log")).open("wb") as log:
        p = subprocess.Popen(
            command,
            cwd=cwd,
            env=env,
            stdin=subprocess.DEVNULL,
            stdout=log,
            stderr=subprocess.STDOUT,
            **options,
        )
    (directory / (role + ".pid")).write_text(
        json.dumps([p.pid, psutil.Process(p.pid).create_time()]), encoding="ascii"
    )
    return p


def rcon(command):
    conn = Rcon(password=read(RUN / "rcon-password"), timeout=3)
    try:
        return conn.cmd(command)
    finally:
        conn.close()


def stop_one(directory, role):
    owner = process(directory, role)
    if not owner:
        return
    if role == "server":
        # Let Minecraft flush the world before exiting, especially on Windows
        # where terminating a process doesn't run JVM shutdown hooks.
        try:
            rcon("stop")
        except OSError:
            pass
        try:
            owner.wait(timeout=90)
        except psutil.TimeoutExpired:
            raise RuntimeError("Server still saving. Check server.log before retrying stop.") from None
    else:
        group = [*reversed(owner.children(recursive=True)), owner]
        for p in group:
            try:
                p.terminate()
            except psutil.NoSuchProcess:
                pass
        _, alive = psutil.wait_procs(group, timeout=8)
        for p in alive:
            try:
                p.kill()
            except psutil.NoSuchProcess:
                pass
    (directory / (role + ".pid")).unlink(missing_ok=True)


def request(addr, path, data=None, timeout=5):
    with LOCAL.open("http://" + addr + path, data=data, timeout=timeout) as response:
        return response.read()


def wait_ready(directory, role, ready, timeout=240):
    until = time.monotonic() + timeout
    while time.monotonic() < until and process(directory, role):
        try:
            if ready():
                return
        except (OSError, ValueError):
            pass
        time.sleep(1)
    raise RuntimeError(f"{role} failed to start. See {directory / (role + '.log')}")


def check_ports(*ports):
    for port in ports:
        with socket.socket() as probe:
            if WIN:
                probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            else:
                probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                probe.bind(("127.0.0.1", port))
            except OSError:
                raise RuntimeError(f"Port {port} is in use. Stop the other game or service first.") from None


class Player:
    def __init__(self, body=""):
        self.directory = RUN
        self.game = CLIENT
        if body:
            key = body.lower().replace("#", "-")
            if not re.fullmatch(r"[a-z0-9_-]+", key):
                raise ValueError("Invalid body name")
            self.directory = RUN / "bodies" / key
            self.game = self.directory / "game"
            self.name, self.port, self.view = json.loads(read(self.directory / "player.json"))
        else:
            self.name = os.getenv("MCA_BOT_NAME") or read(RUN / "bot-name") or "Claude#1"
            self.port = int(os.getenv("MCA_CLIENT_PORT", "25581"))
            self.view = os.getenv("MCA_VIEW_ADDR", "127.0.0.1:8101")
        self.view = view_address(self.view)
        if not re.fullmatch(r"[A-Za-z0-9_#-]{3,16}", self.name):
            raise ValueError("Invalid player name")
        self.addr = f"127.0.0.1:{self.port}"

    def watch(self, launch_browser=False):
        if self.view == "off":
            raise ValueError("Viewer disabled (MCA_VIEW_ADDR=off)")
        try:
            data = json.loads(request(self.view, "/session"))
            if data.get("name") != self.name or not isinstance(data.get("frames"), list):
                raise ValueError("Wrong session")
        except (OSError, ValueError) as exc:
            raise RuntimeError("Viewer offline. Start Golem with the up command.") from exc
        link = f"http://{self.view}/"
        print(link)
        if launch_browser:
            webbrowser.open(link)

    def start(self, home, open_view):
        if not process(RUN, "server"):
            check_ports(25565, 25575, 25580)
            launch(
                RUN,
                "server",
                [
                    home / "bin" / JAVA,
                    "-Xms2G",
                    "-Xmx" + os.getenv("MCA_SERVER_RAM", "4G"),
                    "-jar",
                    "fabric-server-launch.jar",
                    "nogui",
                ],
                SERVER,
                os.environ.copy(),
            )
        wait_ready(RUN, "server", lambda: rcon("list"))
        core = SERVER / "config/bluemap/core.conf"
        if accepted() and "accept-download: false" in (config := read(core)):
            core.write_text(
                config.replace("accept-download: false", "accept-download: true") + "\n", encoding="utf-8"
            )
            rcon("bluemap reload")
        if not process(self.directory, "client"):
            check_ports(self.port, *([] if self.view == "off" else [int(self.view.split(":")[1])]))
            skins = RUN / "skins"
            skins.mkdir(exist_ok=True)
            skin = skins / (self.name + ".png")
            if not skin.exists():
                shutil.copyfile(ROOT / "server/skins/claude.png", skin)
            env = dict(
                os.environ,
                MCA_BOT_NAME=self.name,
                MCA_SERVER="127.0.0.1:25565",
                MCA_CLIENT_PORT=str(self.port),
                MCA_VIEW_ADDR=self.view,
                MCA_SKINS_DIR=str(skins),
                MCA_LOG_DIR=str(self.directory / "agent-logs"),
                MCA_FRAMES_DIR=str(self.directory / "frames"),
                MCA_HIDE_WINDOW=os.getenv("MCA_HIDE_WINDOW", "1"),
            )
            command = portable()
            if self.game != CLIENT:
                command += ["--mc-dir", str(self.game)]
            command += [
                "-u",
                self.name,
                "--resolution",
                os.getenv("MCA_RESOLUTION", "640x360"),
                "--jvm-arg=-Xmx" + os.getenv("MCA_CLIENT_RAM", "3G"),
            ]
            launch(self.directory, "client", command, self.game, env)
        wait_ready(self.directory, "client", lambda: json.loads(request(self.addr, "/client"))["connected"])
        if self.view != "off":
            self.watch(open_view)
            print("Ready. Share the local link and wait for a goal before playing.")

    def status(self):
        print("Setup:", "installed" if installed() else "needed")
        print("Server:", "running" if process(RUN, "server") else "stopped")
        print(self.name + ":", "running" if process(self.directory, "client") else "stopped")

    def frame(self, output, width):
        png = request(self.addr, f"/frame?width={width}", timeout=15)
        if not png.startswith(b"\x89PNG\r\n\x1a\n"):
            raise ValueError("No frame available")
        tmp = output.with_name(output.name + ".part")
        tmp.write_bytes(png)
        tmp.replace(output)
        print(output)


def bodies():
    return [Player(path.parent.name) for path in sorted((RUN / "bodies").glob("*/player.json"))]


def add_body(agent, name):
    kind = {"claude": "Claude", "codex": "Codex", "opencode": "OpenCode", "devin": "Devin"}[agent]
    players = [Player(), *bodies()]
    names = {p.name.lower() for p in players}
    number = next(i for i in range(1, 1000) if f"{kind}#{i}".lower() not in names)
    name = name or f"{kind}#{number}"
    if not re.fullmatch(r"[A-Za-z0-9_#-]{3,16}", name) or name.lower() in names:
        raise ValueError("Choose a unique 3–16 character name")
    directory = RUN / "bodies" / name.lower().replace("#", "-")
    directory.mkdir(parents=True)
    port = next(p for p in range(25601, 26601) if all(b.port != p for b in players))
    view = f"127.0.0.1:{8110 + port - 25600}"
    prepare_game(directory / "game")
    shutil.copyfile(CLIENT / "mods" / MOD, directory / "game/mods" / MOD)
    (RUN / "skins").mkdir(exist_ok=True)
    shutil.copyfile(ROOT / "server/skins" / (agent + ".png"), RUN / "skins" / (name + ".png"))
    (directory / "player.json").write_text(json.dumps([name, port, view]), encoding="ascii")
    print(f"Added {name}. Start it with --body {directory.name} up")


def control(player, args):
    os.environ.update(
        MCA_CLIENT_BRIDGE="http://" + player.addr, MCA_REPORTS=str(player.directory / "reports")
    )
    if args[0] == "mcp":
        return subprocess.call([UV, "run", "--quiet", "--directory", ROOT / "agent", "mca-mcp"])
    os.environ["MCA_ACTION_FRAMES"] = "off"
    from mca_agent import cli

    sys.argv = ["mca", *args]
    cli.main()


def main():
    args = sys.argv[1:]
    body = os.getenv("MCA_BODY", "")
    if args[:1] == ["--body"] and len(args) >= 2:
        body, args = args[1], args[2:]
    player = Player(body)
    if args and args[0] in ("observe", "run", "wait", "skills", "docs", "mcp"):
        return control(player, args)
    parser = argparse.ArgumentParser(
        prog="mca.cmd" if WIN else "./mca",
        description="Golem desktop. Prefix a command with --body NAME to select a player.",
    )
    commands = parser.add_subparsers(dest="action")
    for action in (
        "doctor",
        "status",
        "build",
        "setup",
        "start",
        "up",
        "restart",
        "stop",
        "watch",
        "join",
        "frame",
        "logs",
        "cmd",
        "halt",
        "brief",
        "body",
        "observe",
        "run",
        "wait",
        "skills",
        "docs",
        "mcp",
        "help",
    ):
        sub = commands.add_parser(action)
        if action in ("up", "setup"):
            sub.add_argument(
                "--accept-eula", action="store_true", help="Confirm prior acceptance of the Minecraft EULA"
            )
        if action in ("up", "start", "restart", "watch"):
            sub.add_argument("--open", action="store_true")
        if action == "frame":
            sub.add_argument("file", type=Path, nargs="?", default=player.directory / "frame.png")
            sub.add_argument("width", type=int, nargs="?", default=1280)
        if action == "logs":
            sub.add_argument("role", choices=("server", "client"), nargs="?", default="server")
        if action == "cmd":
            sub.add_argument("command", nargs="+")
        if action == "body":
            opts = sub.add_subparsers(dest="operation")
            opts.add_parser("list")
            add = opts.add_parser("add")
            add.add_argument("agent", choices=("codex", "opencode", "claude", "devin"))
            add.add_argument("name", nargs="?")
    opts = parser.parse_args(args)
    action = opts.action
    if action in (None, "help"):
        parser.print_help()
    elif action in ("doctor", "status"):
        if action == "doctor":
            print("Desktop launcher:", sys.platform, "with uv. Requires a graphical login.")
            print("Setup uses JDK 25 or downloads it to the user cache.")
            if not accepted():
                print("Review https://aka.ms/MinecraftEULA before setup.")
        player.status()
    elif action == "watch":
        player.watch(opts.open)
    elif action == "frame":
        player.frame(opts.file, opts.width)
    elif action == "halt":
        request(player.addr, "/script/stop", b'{"why":"mca halt"}')
    elif action == "logs":
        path = (RUN if opts.role == "server" else player.directory) / (opts.role + ".log")
        print("\n".join(path.read_text(encoding="utf-8", errors="replace").splitlines()[-60:]))
    elif action == "brief":
        if goal := read(player.directory / "goal"):
            print(goal)
        reports = sorted((player.directory / "reports").glob("*.md"))
        if reports:
            print(read(reports[-1])[-1200:])
        print(read(player.directory / "agent-logs/progress.log")[-1200:])
        return control(player, ["observe"])
    elif action == "cmd":
        print(rcon(" ".join(opts.command)))
    elif action == "join":
        print(f"Minecraft Java {MC} → Multiplayer → Direct Connection → 127.0.0.1:25565")
        print(rcon("list"))
    elif action == "body" and opts.operation != "add":
        for p in [player, *bodies()]:
            p.status()
    elif action == "stop" and not RUN.exists():
        print("Stopped")
    else:
        if action in ("up", "setup") and not (accepted() or opts.accept_eula):
            raise ValueError("Review https://aka.ms/MinecraftEULA before using up --accept-eula")
        if action not in ("up", "setup", "stop", "build") and not installed():
            raise ValueError("Setup incomplete. Run the up command first.")
        RUN.mkdir(parents=True, exist_ok=True)
        with FileLock(str(RUN / "desktop.lock"), timeout=1):
            if action in ("stop", "restart"):
                for p in [player] if body else [player, *bodies()]:
                    stop_one(p.directory, "client")
                if not body:
                    stop_one(RUN, "server")
                if action == "stop":
                    print("Stopped")
                    return
            if action == "body":
                return add_body(opts.agent, opts.name)
            if action in ("build", "setup") and process(RUN, "server"):
                raise RuntimeError("Stop Golem before rebuilding or reinstalling")
            home = java_home()
            if action == "build":
                return build(home)
            if action == "setup" or not installed():
                if body:
                    raise ValueError("Run setup without --body")
                setup(home, player.name, opts.accept_eula)
                if action == "setup":
                    print("Installed. Run the start command.")
                    return
            player.start(home, opts.open)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError, psutil.Error, Timeout, subprocess.CalledProcessError) as exc:
        sys.exit(f"error: {exc}")
