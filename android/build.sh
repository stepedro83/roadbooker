#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MODE="${1:-debug}"
IMAGE="${ANDROID_BUILD_IMAGE:-roadbooker/android-sdk:36}"
GRADLE_VERSION="8.10.2"

if [[ "$IMAGE" == "roadbooker/android-sdk:36" ]] && ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  echo "Building local Android builder image ${IMAGE}..."
  docker build -t "$IMAGE" -f "${REPO_ROOT}/android/Dockerfile.builder" "${REPO_ROOT}/android"
fi

case "$MODE" in
  test)
    TASKS=":core:test"
    ;;
  debug)
    TASKS=":core:test :app:assembleDebug"
    ;;
  release)
    TASKS=":core:test :app:bundleRelease :app:assembleRelease"
    ;;
  play)
    TASKS=":core:test :app:bundleRelease :app:assembleRelease"
    if [[ -f "${HOME}/.android/roadbooker-signing.env" ]]; then
      set -a
      # shellcheck disable=SC1091
      source "${HOME}/.android/roadbooker-signing.env"
      set +a
    fi
    ;;
  *)
    echo "Usage: $0 [test|debug|release|play [track] [status] [notes]]" >&2
    exit 1
    ;;
esac

DOCKER_ARGS=(
  run --rm
  -v "${REPO_ROOT}:/workspace"
  -v "roadbooker-gradle-cache:/root/.gradle"
  -w /workspace/android
)

if [[ -n "${ROADBOOKER_KEYSTORE_PATH:-}" && -f "${ROADBOOKER_KEYSTORE_PATH}" ]]; then
  DOCKER_ARGS+=(-v "${ROADBOOKER_KEYSTORE_PATH}:/keystore.jks:ro")
  DOCKER_ARGS+=(-e "ROADBOOKER_KEYSTORE_PATH=/keystore.jks")
fi

for var in ROADBOOKER_KEYSTORE_PASS ROADBOOKER_KEY_ALIAS ROADBOOKER_KEY_PASS; do
  if [[ -n "${!var:-}" ]]; then
    DOCKER_ARGS+=(-e "$var=${!var}")
  fi
done

echo "Building roadbooker-android (${MODE}) using ${IMAGE}..."
docker "${DOCKER_ARGS[@]}" "$IMAGE" bash -lc "
  set -euo pipefail
  GRADLE_BIN=/root/.gradle/wrapper/custom/gradle-${GRADLE_VERSION}/bin/gradle
  if [[ ! -x \"\$GRADLE_BIN\" ]]; then
    mkdir -p /root/.gradle/wrapper/custom
    curl -fsSL \"https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip\" -o /tmp/gradle.zip
    unzip -q /tmp/gradle.zip -d /root/.gradle/wrapper/custom
    rm -f /tmp/gradle.zip
  fi
  \"\$GRADLE_BIN\" --no-daemon ${TASKS}
"

if [[ "$MODE" == "play" ]]; then
  TRACK="${2:-internal}"
  STATUS="${3:-completed}"
  NOTES="${4:-Roadbooker FIM release}"
  PLAY_HOST="${PLAY_RELEASE_HOST:-}"
  PLAY_SCRIPT="${PLAY_RELEASE_SCRIPT:-}"
  if [[ -z "$PLAY_HOST" || -z "$PLAY_SCRIPT" ]]; then
    echo "ERROR: PLAY_RELEASE_HOST and PLAY_RELEASE_SCRIPT must be set (e.g. in ~/.android/roadbooker-signing.env)." >&2
    exit 1
  fi
  REMOTE_AAB="/tmp/roadbooker-app-release.aab"
  LOCAL_AAB="${REPO_ROOT}/android/app/build/outputs/bundle/release/app-release.aab"
  echo "Uploading ${LOCAL_AAB} to Google Play (${TRACK}, ${STATUS}) via ${PLAY_HOST}..."
  scp -O -o ConnectTimeout=10 -o ServerAliveInterval=5 -o ServerAliveCountMax=3 "$LOCAL_AAB" "${PLAY_HOST}:${REMOTE_AAB}"
  NOTES_Q="$(printf '%q' "$NOTES")"
  SCRIPT_Q="$(printf '%q' "$PLAY_SCRIPT")"
  ssh "$PLAY_HOST" "trap 'rm -f ${REMOTE_AAB}' EXIT; python3 ${SCRIPT_Q} --package ch.pedretti.roadbooker --aab '${REMOTE_AAB}' --track '${TRACK}' --status '${STATUS}' --notes ${NOTES_Q}"
fi
