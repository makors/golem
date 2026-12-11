#!/usr/bin/env bash
# Runs Claude Code headless against the minecraft-agent MCP server until the deadline.
# Started by `./mca play`; output goes to run/sessions/<id>/ .
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
GOAL=$1; HOURS=$2; DIR=$3
DEADLINE=$(( $(date +%s) + $(awk "BEGIN{print int($HOURS*3600)}") ))
cd "$DIR"
FIRST="You are playing Minecraft through the minecraft-agent MCP tools, unattended: the user is away and will read your report when they come back. Goal: $GOAL
Play for up to $HOURS hours of real time (until $(date -d @$DEADLINE '+%H:%M')). Never stop to ask questions. Use scripts for long tasks, manual control when stuck, save skills that work, log_progress for important moments. Before you stop, call write_report."
run=1
while (( $(date +%s) < DEADLINE )); do
  left=$(( (DEADLINE - $(date +%s)) / 60 ))
  if (( run == 1 )); then prompt=$FIRST; cont=(); else
    prompt="Keep playing toward the goal ($GOAL). About $left minutes of real time are left. Check status first. Before you stop, update the report with write_report."
    cont=(--continue)
  fi
  echo "=== run $run, $(date '+%F %T'), $left min left" >> play.log
  claude -p "$prompt" "${cont[@]}" --allowedTools "mcp__minecraft-agent" ${MCA_MODEL:+--model "$MCA_MODEL"} \
    --output-format stream-json --verbose >> "transcript.jsonl" 2>> play.log
  code=$?
  # the cost Claude Code reports for this run (the last result line), so ./mca report can add it up
  cost=$(grep '"type":"result"' transcript.jsonl 2>/dev/null | tail -1 | python3 -c 'import json,sys; print(json.loads(sys.stdin.read()).get("total_cost_usd", ""))' 2>/dev/null)
  echo "    exit $code${cost:+, cost \$$cost}" >> play.log
  run=$((run + 1))
  sleep 5
done
echo "=== deadline reached $(date '+%F %T')" >> play.log
