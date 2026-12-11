#!/usr/bin/env bash
# Runs the agent's Minecraft client: a virtual display (Xvfb) unless MCA_DISPLAY points at a real one,
# then the Fabric client through portablemc, joined to the local server in offline mode.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN="${MCA_RUN:-$ROOT/run}"
source "$ROOT/server/versions.env"
CLIENT="$RUN/client"
NAME="${MCA_BOT_NAME:-Claude}"
RES="${MCA_RESOLUTION:-640x360}"

xvfb_bin() {
  if command -v Xvfb >/dev/null; then command -v Xvfb; return; fi
  if [[ -x "$RUN/xvfb/bin/Xvfb" ]]; then echo "$RUN/xvfb/bin/Xvfb"; return; fi
  if command -v nix >/dev/null; then nix build nixpkgs#xorg-server --out-link "$RUN/xvfb" >&2; echo "$RUN/xvfb/bin/Xvfb"; return; fi
  echo "need Xvfb (Debian/Ubuntu: apt install xvfb; Fedora: dnf install xorg-x11-server-Xvfb)" >&2; exit 1
}

XPID=""
if [[ -n "${MCA_DISPLAY:-}" ]]; then
  export DISPLAY="$MCA_DISPLAY"
else
  n=90; while [[ -e /tmp/.X11-unix/X$n || -e /tmp/.X$n-lock ]]; do n=$((n+1)); done
  "$(xvfb_bin)" ":$n" -screen 0 "${RES}x24" -nolisten tcp &
  XPID=$!
  export DISPLAY=":$n"
  sleep 1
fi
trap '[[ -n $XPID ]] && kill $XPID 2>/dev/null' EXIT

# NixOS: the game's own JVM looks for libGL and X11 in the usual places; point it at the nix store.
if [[ -f /etc/NIXOS && -f "$CLIENT/ld-library-path" ]]; then
  export LD_LIBRARY_PATH="$(cat "$CLIENT/ld-library-path")${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
fi

export MCA_SERVER="${MCA_SERVER:-127.0.0.1:25565}"
export MCA_LOG_DIR="${MCA_LOG_DIR:-$RUN/agent-logs}"
export MCA_FRAMES_DIR="${MCA_FRAMES_DIR:-$RUN/frames}"
export MCA_CLIENT_PORT="${MCA_CLIENT_PORT:-25581}"
export MCA_VIEW_ADDR="${MCA_VIEW_ADDR:-127.0.0.1:8101}"
export MCA_SKINS_DIR="${MCA_SKINS_DIR:-$RUN/skins}"
# an extra body runs the same install from its own game dir (options, mods, logs): MCA_MC_DIR
uvx --quiet "portablemc==$PORTABLEMC_VERSION" --main-dir "$CLIENT" start ${MCA_MC_DIR:+--mc-dir "$MCA_MC_DIR"} "fabric:$MC_VERSION:$FABRIC_LOADER" \
  -u "$NAME" --resolution "$RES" --jvm-arg="-Xmx${MCA_CLIENT_RAM:-3G}"
