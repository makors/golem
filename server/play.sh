#!/usr/bin/env bash
# Runs an agent CLI headless against the minecraft-agent MCP server until the deadline.
# Started by `./mca play`; output goes to run/sessions/<id>/ (or run/bodies/<Name>/sessions/<id>/).
# MCA_AGENT: claude (default), codex, opencode or devin. MCA_MCP_NAME: the MCP server name the agent knows.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# The CLI runs in the timed service, but its Lua script runs in Minecraft.
if [[ $1 == --cleanup ]]; then
  if [[ ${SERVICE_RESULT:-} == timeout ]]; then
    curl -fsS --noproxy '*' --max-time 5 -d '{"why":"play deadline"}' "http://127.0.0.1:$MCA_CLIENT_PORT/script/stop" >/dev/null
  fi
  exit 0
fi
GOAL=$1; LIMIT=$2; DIR=$3; DURATION=$4
AGENT=${MCA_AGENT:-claude}; MCP=${MCA_MCP_NAME:-minecraft-agent}; NAME=${MCA_BOT_NAME:-Claude}
DEADLINE=$(( $(date +%s) + LIMIT ))
cd "$DIR"
REPORTS="$(dirname "$(dirname "$DIR")")/reports"
FINISH="After you verify the goal is fully met, call stop with report and goal_complete=true. Otherwise leave it false."
rm -f "$REPORTS/.goal-complete"
FIRST="You are playing Minecraft as the player $NAME through the $MCP MCP tools, unattended: the user is away and will read your report when they come back. Goal: $GOAL
Play until $(date -d @$DEADLINE '+%H:%M:%S') at the latest ($DURATION). The session ends automatically, so leave time to save your report. Never stop to ask questions. Play only through Lua scripts with run. Save reusable code with skills. Use log() for progress. Other players or agents may be in the world: read chat events and answer with chat or whisper. Before you stop, save a report with stop. $FINISH"

run_agent() { # prompt, continue(0/1)
  local prompt=$1 cont=$2
  case "$AGENT" in
    claude)
      local c=(); (( cont )) && c=(--continue)
      claude -p "$prompt" "${c[@]}" --allowedTools "mcp__$MCP" ${MCA_MODEL:+--model "$MCA_MODEL"} \
        --output-format stream-json --verbose >> transcript.jsonl 2>> play.log ;;
    codex)
      if (( cont )); then codex exec resume --last --skip-git-repo-check --dangerously-bypass-approvals-and-sandbox ${MCA_MODEL:+-m "$MCA_MODEL"} "$prompt"
      else codex exec --skip-git-repo-check --dangerously-bypass-approvals-and-sandbox ${MCA_MODEL:+-m "$MCA_MODEL"} "$prompt"; fi >> output.log 2>&1 ;;
    opencode)
      local c=(); (( cont )) && c=(--continue)
      opencode run --auto "${c[@]}" ${MCA_MODEL:+--model "$MCA_MODEL"} "$prompt" >> output.log 2>&1 ;;
    devin)
      local c=(); (( cont )) && c=(--continue)
      devin -p "${c[@]}" --permission-mode dangerous ${MCA_MODEL:+--model "$MCA_MODEL"} -- "$prompt" >> output.log 2>&1 ;;
  esac
}

run=1
while (( $(date +%s) < DEADLINE )); do
  left=$(( (DEADLINE - $(date +%s)) / 60 ))
  # a restart with only minutes left just rewrites the report; the last run already wrote one
  if (( run > 1 && left < 5 )); then echo "=== $left min left, not restarting" >> play.log; break; fi
  if (( run == 1 )); then prompt=$FIRST; cont=0; else
    prompt="Keep playing toward the goal ($GOAL). About $left minutes of real time are left. Check status and chat first. Before you stop, save the report with stop. $FINISH"
    cont=1
  fi
  echo "=== run $run ($AGENT), $(date '+%F %T'), $left min left" >> play.log
  run_agent "$prompt" "$cont"
  code=$?
  # Claude Code's cost so far for this session (with --continue it is a running total, so the last line counts)
  cost=""
  [[ $AGENT == claude ]] && cost=$(grep '"type":"result"' transcript.jsonl 2>/dev/null | tail -1 | python3 -c 'import json,sys; print(json.loads(sys.stdin.read()).get("total_cost_usd", ""))' 2>/dev/null)
  echo "    exit $code${cost:+, cost \$$cost}" >> play.log
  if [[ -f "$REPORTS/.goal-complete" ]]; then
    echo "=== agent reported goal complete" >> play.log
    exit 0
  fi
  if (( code != 0 )); then
    echo "Agent CLI failed ($code). Check sign-in, MCP registration and logs in $DIR." | tee -a play.log >&2
    exit "$code"
  fi
  run=$((run + 1))
  sleep 5
done
echo "=== deadline reached $(date '+%F %T')" >> play.log
