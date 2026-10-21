#!/usr/bin/env bash
# Real, disposable MySQL 8.4 only. Never connects to an existing service or sources credential files.
set -Eeuo pipefail
# Even --no-defaults clients may otherwise read .mylogin.cnf or an inherited password.
unset MYSQL_PWD MYSQL_TEST_LOGIN_FILE
SCENARIO_REPOSITORY=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
SCENARIO_MYSQLD=${SCENARIO_MYSQLD:-$(command -v mysqld)}
SCENARIO_MYSQLADMIN="$(dirname -- "$SCENARIO_MYSQLD")/mysqladmin"
SCENARIO_MYSQL="$(dirname -- "$SCENARIO_MYSQLD")/mysql"
"$SCENARIO_MYSQLD" --no-defaults --version | grep -Eq 'Ver 8\.4\.' || {
  echo 'Native integration tests require an installed MySQL 8.4 server.' >&2; exit 1;
}
test -x "$SCENARIO_MYSQLADMIN" && test -x "$SCENARIO_MYSQL"
SCENARIO_ROOT=$(mktemp -d /tmp/boardbuddy-native-mysql.XXXXXX)
SCENARIO_DATA="$SCENARIO_ROOT/data"
SCENARIO_SOCKET="$SCENARIO_ROOT/mysql.sock"
SCENARIO_PID=''
SCENARIO_PASSWORD=$(openssl rand -hex 24)
SCENARIO_PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')
cleanup() {
  local result=$?
  trap - EXIT
  if [[ -n "$SCENARIO_PID" ]]; then
    kill -TERM "$SCENARIO_PID" 2>/dev/null || true
    wait "$SCENARIO_PID" 2>/dev/null || true
  fi
  # Retain only this runner's private diagnostic log; no user database/volume is removed.
  if [[ $result -ne 0 && -f "$SCENARIO_ROOT/mysql.log" ]]; then
    install -d "$SCENARIO_REPOSITORY/build/native-mysql"
    install -m 0600 "$SCENARIO_ROOT/mysql.log" "$SCENARIO_REPOSITORY/build/native-mysql/last-failure.log"
  fi
  case "$SCENARIO_ROOT" in
    /tmp/boardbuddy-native-mysql.*)
      [[ -d "$SCENARIO_ROOT" && ! -L "$SCENARIO_ROOT" ]] && rm -rf -- "$SCENARIO_ROOT" ;;
    *) echo 'Refusing unexpected temporary-directory cleanup target' >&2 ;;
  esac
  exit "$result"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
"$SCENARIO_MYSQLD" --no-defaults --initialize-insecure --datadir="$SCENARIO_DATA" --log-error="$SCENARIO_ROOT/mysql.log"
"$SCENARIO_MYSQLD" --no-defaults --datadir="$SCENARIO_DATA" --socket="$SCENARIO_SOCKET" \
  --port="$SCENARIO_PORT" --bind-address=127.0.0.1 --mysqlx=0 --skip-log-bin \
  --innodb-buffer-pool-size=64M --innodb-redo-log-capacity=64M --default-time-zone=+09:00 \
  --pid-file="$SCENARIO_ROOT/mysql.pid" --log-error="$SCENARIO_ROOT/mysql.log" &
SCENARIO_PID=$!
SCENARIO_READY=false
for ((attempt=0; attempt<60; attempt++)); do
  kill -0 "$SCENARIO_PID" 2>/dev/null || { echo 'Disposable MySQL exited during startup.' >&2; exit 1; }
  if "$SCENARIO_MYSQLADMIN" --no-defaults --no-login-paths --protocol=SOCKET --socket="$SCENARIO_SOCKET" --user=root ping --silent >/dev/null 2>&1; then
    SCENARIO_READY=true; break
  fi
  sleep 0.5
done
[[ $SCENARIO_READY == true ]] || { echo 'Disposable MySQL startup timed out.' >&2; exit 1; }
# Password is generated for synthetic tests, passed only through stdin/environment, never argv/logs.
printf "ALTER USER 'root'@'localhost' IDENTIFIED BY '%s';\n" "$SCENARIO_PASSWORD" \
  | "$SCENARIO_MYSQL" --no-defaults --no-login-paths --protocol=SOCKET --socket="$SCENARIO_SOCKET" --user=root
export BOARD_BUDDY_TEST_MYSQL_PORT="$SCENARIO_PORT"
export BOARD_BUDDY_TEST_MYSQL_DIRECTORY="$SCENARIO_DATA"
export BOARD_BUDDY_TEST_MYSQL_PASSWORD="$SCENARIO_PASSWORD"
echo 'Running integration scenarios on isolated native MySQL 8.4; no existing service or data is used.'
cd -- "$SCENARIO_REPOSITORY"
if [[ $# -eq 0 ]]; then
  ./gradlew integrationTest
else
  ./gradlew "$@"
fi
