#!/usr/bin/env bash
# Checks that this machine has everything the series needs.
# Usage: ./scripts/check-setup.sh
#
# Override the models with CHAT_MODEL and EMBEDDING_MODEL, and Ollama's
# address with OLLAMA_HOST, if you use different ones.

CHAT_MODEL="${CHAT_MODEL:-llama3.1:8b}"
EMBEDDING_MODEL="${EMBEDDING_MODEL:-nomic-embed-text}"
OLLAMA_URL="${OLLAMA_HOST:-http://localhost:11434}"
[[ "$OLLAMA_URL" == http* ]] || OLLAMA_URL="http://$OLLAMA_URL"

failures=0
ok()   { printf '  \033[32mok\033[0m    %s\n' "$1"; }
fail() { printf '  \033[31mmissing\033[0m %s\n        %s\n' "$1" "$2"; failures=$((failures + 1)); }

# major version of "21.0.5" or "1.8.0" style strings
major() { local v="${1#1.}"; echo "${v%%.*}"; }

echo "Checking your setup for the local RAG chatbot series"
echo

# Java 21 or newer
if command -v java >/dev/null 2>&1; then
    java_version=$(java -version 2>&1 | awk -F'"' '/version/ { print $2; exit }')
    if [ "$(major "$java_version")" -ge 21 ] 2>/dev/null; then
        ok "Java $java_version"
    else
        fail "Java 21 or newer (found $java_version)" "Install a JDK 21+, for example from https://adoptium.net"
    fi
else
    fail "Java 21 or newer" "Install a JDK 21+, for example from https://adoptium.net"
fi

# Docker, with the daemon running
if command -v docker >/dev/null 2>&1; then
    if docker info >/dev/null 2>&1; then
        ok "Docker $(docker version --format '{{.Server.Version}}' 2>/dev/null)"
    else
        fail "Docker is installed but not running" "Start Docker Desktop (or the Docker daemon) and run this again"
    fi
else
    fail "Docker" "Install Docker Desktop from https://www.docker.com/products/docker-desktop"
fi

# Node for the Angular frontend (part 7): 22.22.3+, 24.15+ or 26+
if command -v node >/dev/null 2>&1; then
    node_version=$(node --version | tr -d v)
    IFS=. read -r n_major n_minor n_patch <<<"$node_version"
    if { [ "$n_major" -eq 22 ] && { [ "$n_minor" -gt 22 ] || { [ "$n_minor" -eq 22 ] && [ "$n_patch" -ge 3 ]; }; }; } ||
       { [ "$n_major" -eq 24 ] && [ "$n_minor" -ge 15 ]; } ||
       [ "$n_major" -ge 26 ]; then
        ok "Node $node_version"
    else
        fail "Node 22.22.3+, 24.15+ or 26+ (found $node_version)" "Install a current Node LTS from https://nodejs.org"
    fi
else
    fail "Node" "Install a current Node LTS from https://nodejs.org"
fi

# Ollama, running, with both models pulled
if curl -s --max-time 3 "$OLLAMA_URL/api/version" >/dev/null 2>&1; then
    ok "Ollama is running at $OLLAMA_URL"
    for model in "$CHAT_MODEL" "$EMBEDDING_MODEL"; do
        if curl -s --max-time 5 "$OLLAMA_URL/api/show" -d "{\"model\": \"$model\"}" | grep -q '"modelfile"'; then
            ok "Model $model"
        else
            fail "Model $model" "Run: ollama pull $model"
        fi
    done
else
    fail "Ollama at $OLLAMA_URL" "Install it from https://ollama.com/download and start it (open the app, or run: ollama serve)"
fi

# Memory: a guideline, not a hard requirement
if [ "$(uname)" = "Darwin" ]; then
    mem_gb=$(( $(sysctl -n hw.memsize) / 1024 / 1024 / 1024 ))
elif [ -r /proc/meminfo ]; then
    mem_gb=$(( $(awk '/MemTotal/ { print $2 }' /proc/meminfo) / 1024 / 1024 ))
fi
if [ -n "${mem_gb:-}" ]; then
    if [ "$mem_gb" -ge 16 ]; then
        ok "${mem_gb} GB of memory"
    else
        printf '  \033[33mnote\033[0m  %s GB of memory: it can work, but use a smaller chat model, such as llama3.2:3b\n' "$mem_gb"
    fi
fi

echo
if [ "$failures" -eq 0 ]; then
    echo "All set. Next: docker compose up -d, to check the database starts."
else
    echo "$failures thing(s) to fix before you start."
    exit 1
fi
