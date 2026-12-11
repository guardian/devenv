#!/usr/bin/env bash
# Docker creates new volumes owned by root. Runs from the workspace folder, where the volume is mounted.

ok()    { printf "\033[1;32m[...] %s\033[0m\n" "$*"; }
log()   { printf "\033[1;36m[...] %s\033[0m\n" "$*"; }

log "Ensuring correct ownership of the node_modules volume."
sudo chown "$(id -u):$(id -g)" node_modules
ok "node_modules is owned by $(whoami)."
