#!/bin/bash

set -Eeuo pipefail

PROC_NAME="CS_WX_API"

BASE_DIR="$(cd "$(dirname "$0")" && pwd)"
BIN_DIR="${BASE_DIR}/bin"

PID_FILE="${BIN_DIR}/${PROC_NAME}.pid"

GRACEFUL_TIMEOUT=15
FORCE_SHUTDOWN=false
PROCESS_PID=""


usage() {
    echo "Usage: $0 [-f|--force] [-t|--timeout SEC]"
    echo "  -f, --force        SIGKILL로 즉시 종료합니다."
    echo "  -t, --timeout SEC  SIGTERM 종료 대기 시간입니다. 기본값: ${GRACEFUL_TIMEOUT}초"
}


fail() {
    echo "Error: $1" >&2
    exit 1
}


parse_arguments() {
    while [ "$#" -gt 0 ]; do
        case "$1" in
            -f|--force)
                FORCE_SHUTDOWN=true
                shift
                ;;
            -t|--timeout)
                [ "$#" -ge 2 ] || fail "timeout 값이 필요합니다."
                [[ "$2" =~ ^[1-9][0-9]*$ ]] || fail "timeout은 1 이상의 정수여야 합니다: $2"
                GRACEFUL_TIMEOUT=$2
                shift 2
                ;;
            -h|--help)
                usage
                exit 0
                ;;
            *)
                fail "지원하지 않는 인자입니다: $1"
                ;;
        esac
    done
}


is_running() {
    local pid=$1
    local state

    kill -0 "$pid" 2>/dev/null || return 1
    state=$(ps -p "$pid" -o stat= 2>/dev/null || true)
    [[ "$state" != Z* ]]
}


is_expected_process() {
    local pid=$1
    local command_line

    command_line=$(ps -p "$pid" -o args= 2>/dev/null || true)
    [[ "$command_line" == *"-DPROC=${PROC_NAME}"* ]]
}


find_running_processes() {
    pgrep -af -- "[j]ava.*-DPROC=${PROC_NAME}([[:space:]]|$)" 2>/dev/null || true
}


confirm_not_running() {
    local running_processes

    running_processes=$(find_running_processes)
    if [ -n "$running_processes" ]; then
        echo "$running_processes" >&2
        fail "PID 파일 없이 실행 중인 ${PROC_NAME} 프로세스가 있습니다. 수동으로 확인하세요."
    fi

    echo "${PROC_NAME}은 실행 중이 아닙니다."
    return 1
}


get_pid() {
    local pid

    if [ ! -f "$PID_FILE" ]; then
        confirm_not_running
        return $?
    fi

    pid=$(cat "$PID_FILE" 2>/dev/null || true)
    if ! [[ "$pid" =~ ^[1-9][0-9]*$ ]]; then
        echo "유효하지 않은 PID 파일을 삭제합니다: ${PID_FILE}"
        rm -f -- "$PID_FILE"
        confirm_not_running
        return $?
    fi

    if ! is_running "$pid"; then
        echo "Stale PID 파일을 삭제합니다: ${PID_FILE}"
        rm -f -- "$PID_FILE"
        confirm_not_running
        return $?
    fi

    is_expected_process "$pid" || fail "PID ${pid}가 ${PROC_NAME} 프로세스가 아니므로 종료하지 않습니다."
    PROCESS_PID=$pid
}


wait_for_stop() {
    local pid=$1
    local timeout=$2
    local elapsed

    for ((elapsed = 1; elapsed <= timeout; elapsed++)); do
        sleep 1
        if ! is_running "$pid"; then
            rm -f -- "$PID_FILE"
            echo "${PROC_NAME} 종료 완료. (${elapsed}s)"
            return 0
        fi

        if [ $((elapsed % 5)) -eq 0 ]; then
            echo "종료 대기 중... (${elapsed}/${timeout}s)"
        fi
    done

    return 1
}


force_shutdown() {
    local pid=$1

    echo "SIGKILL 전송: PID ${pid}"
    kill -KILL "$pid" 2>/dev/null || true

    if wait_for_stop "$pid" 3; then
        return 0
    fi

    fail "PID ${pid} 프로세스를 강제 종료하지 못했습니다."
}


graceful_shutdown() {
    local pid=$1

    echo "SIGTERM 전송: PID ${pid}"
    kill -TERM "$pid" 2>/dev/null || fail "PID ${pid}에 SIGTERM을 전송하지 못했습니다."

    if wait_for_stop "$pid" "$GRACEFUL_TIMEOUT"; then
        return 0
    fi

    echo "Graceful shutdown timeout (${GRACEFUL_TIMEOUT}s). 강제 종료를 진행합니다."
    force_shutdown "$pid"
}


main() {
    local pid

    parse_arguments "$@"

    command -v pgrep >/dev/null 2>&1 || fail "필수 명령을 찾을 수 없습니다: pgrep"

    if ! get_pid; then
        exit 0
    fi

    pid=$PROCESS_PID

    echo "${PROC_NAME} 종료. PID: ${pid}"

    if [ "$FORCE_SHUTDOWN" = true ]; then
        force_shutdown "$pid"
    else
        graceful_shutdown "$pid"
    fi
}


main "$@"
