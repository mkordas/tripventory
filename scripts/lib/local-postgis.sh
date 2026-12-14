#!/usr/bin/env bash
# Docker-free PostgreSQL + PostGIS (and a JDK 21 when the machine has none) via micromamba, kept in .local/demo/.
# Sourced by scripts/run-local-demo.sh and scripts/run-web-e2e.sh; not executable on its own.
#
#   local_postgis_init <root-dir>      set paths (HOME_DIR, ENV_DIR, PGDATA, LOG_DIR, DB_PORT)
#   local_postgis_toolchain [--java-only]  install missing packages, export JAVA_HOME/PATH
#   local_postgis_start [--fresh]      initdb (once), start on 127.0.0.1:$DB_PORT, create the database, export DB_*
#   local_postgis_stop                 stop it if this shell started it
# Expects say/die/have helpers; defines minimal ones when the caller has none.

declare -F say >/dev/null || say() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }
declare -F die >/dev/null || die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
declare -F have >/dev/null || have() { command -v "$1" >/dev/null 2>&1; }

PG_STARTED=false
PG_RUN=() # command prefix; `runuser -u tvpostgres --` when running as root (PostgreSQL refuses to run as root)

# Cloud agent containers run as root and PostgreSQL refuses that: run the server as a dedicated unprivileged user.
_pg_prepare_user() {
  PG_RUN=()
  [[ "$(id -u)" -eq 0 ]] || return 0
  have runuser || die "Running as root needs 'runuser' to start PostgreSQL as an unprivileged user."
  id tvpostgres >/dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin tvpostgres \
    || die "Could not create the unprivileged 'tvpostgres' user PostgreSQL needs when run as root."
  PG_RUN=(runuser -u tvpostgres --)
  touch "$LOG_DIR/postgres.log" "$LOG_DIR/initdb.log"
  chown tvpostgres "$LOG_DIR/postgres.log" "$LOG_DIR/initdb.log"
  # The server user must be able to reach the env and data directories.
  local d="$HOME_DIR"
  while [[ "$d" != "/" ]]; do chmod o+x "$d" 2>/dev/null || true; d="$(dirname "$d")"; done
  chmod -R o+rX "$ENV_DIR" 2>/dev/null || true
  mkdir -p "$PGDATA"; chown tvpostgres "$PGDATA"; chmod 700 "$PGDATA"
}

local_postgis_init() {
  local root="$1"
  HOME_DIR="$root/.local/${2:-demo}"
  MM_BIN="$HOME_DIR/bin/micromamba"
  ENV_DIR="$HOME_DIR/env"
  PGDATA="$HOME_DIR/pgdata"
  LOG_DIR="$HOME_DIR/logs"
  DB_PORT="${TRIPVENTORY_DEMO_DB_PORT:-54329}"
  MICROMAMBA_VERSION="${MICROMAMBA_VERSION:-latest}"
  mkdir -p "$HOME_DIR/bin" "$LOG_DIR"
}

# True when `docker compose` can actually run: CLI present and daemon reachable.
docker_usable() { have docker && docker info >/dev/null 2>&1; }

platform() {
  local os arch
  os="$(uname -s)"; arch="$(uname -m)"
  case "$os-$arch" in
    Darwin-arm64) echo osx-arm64 ;;
    Darwin-x86_64) echo osx-64 ;;
    Linux-x86_64) echo linux-64 ;;
    Linux-aarch64|Linux-arm64) echo linux-aarch64 ;;
    *) die "Unsupported platform $os $arch" ;;
  esac
}

java_major() { "$1" -version 2>&1 | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p' | head -n1; }

system_java_ok() {
  have java && [[ "$(java_major java)" -ge 21 ]] 2>/dev/null && have jwebserver
}

find_private_java() {
  local c
  for c in "$ENV_DIR/bin/java" "$ENV_DIR/lib/jvm/bin/java" "$ENV_DIR"/lib/jvm/*/bin/java "$ENV_DIR"/jre/bin/java; do
    [[ -x "$c" ]] && { echo "$c"; return 0; }
  done
  return 1
}

local_postgis_toolchain() {
  have curl || die "curl is required (it ships with macOS and every common Linux)."
  have tar || die "tar is required."
  local need_packages=()
  [[ "${1:-}" == "--java-only" || ( -x "$ENV_DIR/bin/postgres" && -f "$(ls "$ENV_DIR"/share/extension/postgis.control "$ENV_DIR"/share/postgresql/extension/postgis.control 2>/dev/null | head -n1)" ) ]] \
    || need_packages+=("postgresql=18" "postgis")
  if ! system_java_ok && [[ ! -x "$ENV_DIR/bin/jwebserver" ]]; then
    need_packages+=("openjdk=21")
  fi

  if (( ${#need_packages[@]} > 0 )); then
    say "Installing ${need_packages[*]} into .local/demo (one-time, no admin rights needed)"
    if [[ ! -x "$MM_BIN" ]]; then
      local archive="$HOME_DIR/micromamba.tar.bz2"
      echo "Downloading micromamba ($(platform))..."
      curl -fL --progress-bar -o "$archive" "https://micro.mamba.pm/api/micromamba/$(platform)/$MICROMAMBA_VERSION"
      tar -xjf "$archive" -C "$HOME_DIR" bin/micromamba
      rm -f "$archive"
      [[ -x "$MM_BIN" ]] || die "micromamba was not unpacked to $MM_BIN"
    fi
    echo "micromamba $("$MM_BIN" --version)"
    export MAMBA_ROOT_PREFIX="$HOME_DIR/mamba"
    if [[ -d "$ENV_DIR/conda-meta" ]]; then
      "$MM_BIN" install -y -p "$ENV_DIR" -c conda-forge "${need_packages[@]}"
    else
      "$MM_BIN" create -y -p "$ENV_DIR" -c conda-forge "${need_packages[@]}"
    fi
  fi

  local java_bin
  if system_java_ok; then
    java_bin="$(command -v java)"
  else
    java_bin="$(find_private_java)" || {
      echo "No JDK found in $ENV_DIR (looked for java in bin/ and lib/jvm/). Installing it now..." >&2
      export MAMBA_ROOT_PREFIX="$HOME_DIR/mamba"
      "$MM_BIN" install -y -p "$ENV_DIR" -c conda-forge "openjdk=21"
      java_bin="$(find_private_java)" || die "openjdk was installed but no java executable was found under $ENV_DIR"
    }
  fi
  local java_home
  java_home="$("$java_bin" -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java.home = //p' | head -n1 || true)"
  [[ -n "$java_home" ]] || die "Could not determine JAVA_HOME from $java_bin"
  export JAVA_HOME="$java_home"
  export PATH="$JAVA_HOME/bin:$ENV_DIR/bin:$PATH"
  say "Using $(java -version 2>&1 | head -n1)"
}

local_postgis_start() {
  local fresh=false
  [[ "${1:-}" == "--fresh" ]] && fresh=true
  _pg_prepare_user
  if $fresh && [[ -d "$PGDATA" ]]; then
    say "Removing the previous demo database"
    ${PG_RUN[@]+"${PG_RUN[@]}"} "$ENV_DIR/bin/pg_ctl" -D "$PGDATA" -m immediate stop >/dev/null 2>&1 || true
    rm -rf "$PGDATA"
    _pg_prepare_user
  fi
  if [[ ! -f "$PGDATA/PG_VERSION" ]]; then
    say "Creating the demo PostgreSQL/PostGIS database"
    ${PG_RUN[@]+"${PG_RUN[@]}"} "$ENV_DIR/bin/initdb" -D "$PGDATA" -U tripventory --auth=trust --encoding=UTF8 --locale=C >"$LOG_DIR/initdb.log" 2>&1 \
      || { cat "$LOG_DIR/initdb.log" >&2; die "initdb failed"; }
  fi
  say "Starting PostgreSQL on 127.0.0.1:$DB_PORT"
  # No unix socket (avoids macOS path-length limits); loopback only, trust auth, so nothing outside this machine can connect.
  ${PG_RUN[@]+"${PG_RUN[@]}"} "$ENV_DIR/bin/pg_ctl" -D "$PGDATA" -l "$LOG_DIR/postgres.log" -w \
    -o "-p $DB_PORT -c listen_addresses=127.0.0.1 -c unix_socket_directories= -c fsync=off -c synchronous_commit=off" start >/dev/null \
    || { tail -n 30 "$LOG_DIR/postgres.log" >&2; die "PostgreSQL did not start"; }
  PG_STARTED=true
  if ! "$ENV_DIR/bin/psql" -h 127.0.0.1 -p "$DB_PORT" -U tripventory -d postgres -Atqc "SELECT 1 FROM pg_database WHERE datname='tripventory'" | grep -q 1; then
    "$ENV_DIR/bin/createdb" -h 127.0.0.1 -p "$DB_PORT" -U tripventory tripventory
  fi
  export DB_URL="jdbc:postgresql://127.0.0.1:$DB_PORT/tripventory"
  export DB_USERNAME="tripventory"
  export DB_PASSWORD="demo-local-only"
}

local_postgis_stop() {
  if $PG_STARTED; then ${PG_RUN[@]+"${PG_RUN[@]}"} "$ENV_DIR/bin/pg_ctl" -D "$PGDATA" -m fast stop >/dev/null 2>&1 || true; fi
}
