#!/bin/bash

set -Eeuo pipefail

PROC_NAME="CS_WX_API"

BASE_DIR="$(cd "$(dirname "$0")/.." && pwd)"
BIN_DIR="${BASE_DIR}/bin"

STOP_SCRIPT="${BIN_DIR}/stop.sh"
START_SCRIPT="${BIN_DIR}/start.sh"


fail() {
    echo "Error: $1" >&2
    exit 1
}


validate_environment() {
    [ -x "$STOP_SCRIPT" ] || fail "stop.sh 파일이 없거나 실행 권한이 없습니다: ${STOP_SCRIPT}"
    [ -x "$START_SCRIPT" ] || fail "start.sh 파일이 없거나 실행 권한이 없습니다: ${START_SCRIPT}"
}


main() {
    case "${1:-}" in
        ""|log)
            ;;
        -h|--help)
            echo "Usage: $0 [log]"
            exit 0
            ;;
        *)
            fail "지원하지 않는 인자입니다: $1 (Usage: $0 [log])"
            ;;
    esac

    [ "$#" -le 1 ] || fail "인자는 하나만 지정할 수 있습니다. (Usage: $0 [log])"

    validate_environment

    echo
    echo "${PROC_NAME} 재시작"
    "$STOP_SCRIPT"
    "$START_SCRIPT" "$@"
}


main "$@"

