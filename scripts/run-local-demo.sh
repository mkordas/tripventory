#!/usr/bin/env bash
# One command to try the Tripventory web app with a large synthetic travel history, already signed in.
#
#   scripts/run-local-demo.sh            build (first run only) and start everything, print the link
#   scripts/run-local-demo.sh --fresh    throw the demo database away and start from scratch
#   scripts/run-local-demo.sh --smoke    start, check the services and the demo data, stop (for CI)
#   scripts/run-local-demo.sh --clean    delete stale build output first (backend, shared, web UI, Kotlin caches), stop Gradle daemons
#   scripts/run-local-demo.sh --verbose  show every Gradle line while building (default: step lines plus a live progress ticker)
#   scripts/run-local-demo.sh --cities[=SET]  also import a GeoNames city list so trip search finds (almost) every city; SET is one of
#                                        cities15000, cities5000, cities1000 (default), cities500 (~200k places, most complete).
#                                        One-time download from geonames.org (CC BY 4.0); add --city-names for every language's names
#                                        (a ~200 MB extra download and a much longer import)
#   (flags combine: --clean --verbose --fresh --cities)
#
# Runs on macOS (Apple silicon and Intel) and Linux. It needs no Docker, Homebrew, sudo or global installs:
# everything it provisions lives in .local/demo/ inside the checkout (delete that folder to uninstall).
#   - micromamba (one ~10 MB static binary) installs a private PostgreSQL + PostGIS, and a JDK 21 only when the
#     machine has none. Anything already present is used as is.
#   - Gradle (via ./gradlew) builds the backend and the Compose web UI. Android and iOS are never built.
# "Signed in": the backend's `local` profile uses one fixed development user, so the web app opens straight into it.
# This is for local testing only; never expose these ports.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

FRESH=false
SMOKE=false
CLEAN=false
VERBOSE=false
CITIES=""
CITY_NAMES=false
for arg in "$@"; do
  case "$arg" in
    --fresh) FRESH=true ;;
    --smoke) SMOKE=true ;;
    --clean) CLEAN=true ;;
    -v|--verbose) VERBOSE=true ;;
    --cities) CITIES="cities1000" ;;
    --cities=*) CITIES="${arg#--cities=}"
      case "$CITIES" in cities15000|cities5000|cities1000|cities500) ;; *) echo "Unknown city list: $CITIES (use cities15000, cities5000, cities1000 or cities500)" >&2; exit 2 ;; esac ;;
    --city-names) CITY_NAMES=true ;;
    -h|--help) sed -n '2,22p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $arg (try --help)" >&2; exit 2 ;;
  esac
done

HOME_DIR="$ROOT_DIR/.local/demo"
MM_BIN="$HOME_DIR/bin/micromamba"
ENV_DIR="$HOME_DIR/env"
PGDATA="$HOME_DIR/pgdata"
LOG_DIR="$HOME_DIR/logs"
DB_PORT="${TRIPVENTORY_DEMO_DB_PORT:-54329}"
BACKEND_PORT=8081 # fixed: the web build calls http://127.0.0.1:8081
WEB_PORT=8080     # fixed: the local profile's CORS allows http://127.0.0.1:8080
MICROMAMBA_VERSION="${MICROMAMBA_VERSION:-latest}"
mkdir -p "$HOME_DIR/bin" "$LOG_DIR"

# Never fail silently: name the line and command that stopped the script.
trap 'printf "\nERROR: line %s failed (exit %s): %s\n" "$LINENO" "$?" "$BASH_COMMAND" >&2' ERR
set -o errtrace

say() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }

have curl || die "curl is required (it ships with macOS and every common Linux)."
have tar || die "tar is required."

# ---------------------------------------------------------------- process management
BACKEND_PID=""
WEB_PID=""
PG_STARTED=false
cleanup() {
  local code=$?
  trap - EXIT INT TERM
  [[ -n "$WEB_PID" ]] && kill "$WEB_PID" 2>/dev/null || true
  [[ -n "$BACKEND_PID" ]] && kill "$BACKEND_PID" 2>/dev/null && wait "$BACKEND_PID" 2>/dev/null || true
  if $PG_STARTED; then "$ENV_DIR/bin/pg_ctl" -D "$PGDATA" -m fast stop >/dev/null 2>&1 || true; fi
  exit "$code"
}
trap cleanup EXIT INT TERM

port_free() { ! (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
for port in "$WEB_PORT" "$BACKEND_PORT"; do
  port_free "$port" || die "Port $port is already in use. Stop whatever listens there (an earlier run of this script?) and retry."
done

# ---------------------------------------------------------------- toolchain (micromamba)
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

need_packages=()
[[ -x "$ENV_DIR/bin/postgres" && -f "$(ls "$ENV_DIR"/share/extension/postgis.control "$ENV_DIR"/share/postgresql/extension/postgis.control 2>/dev/null | head -n1)" ]] \
  || need_packages+=("postgresql=18" "postgis")
if ! system_java_ok && [[ ! -x "$ENV_DIR/bin/jwebserver" ]]; then
  need_packages+=("openjdk=21")
fi

if (( ${#need_packages[@]} > 0 )); then
  say "Installing ${need_packages[*]} into .local/demo (one-time, no admin rights needed)"
  if [[ ! -x "$MM_BIN" ]]; then
    MM_ARCHIVE="$HOME_DIR/micromamba.tar.bz2"
    echo "Downloading micromamba ($(platform))..."
    curl -fL --progress-bar -o "$MM_ARCHIVE" "https://micro.mamba.pm/api/micromamba/$(platform)/$MICROMAMBA_VERSION"
    tar -xjf "$MM_ARCHIVE" -C "$HOME_DIR" bin/micromamba
    rm -f "$MM_ARCHIVE"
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

find_private_java() {
  local c
  for c in "$ENV_DIR/bin/java" "$ENV_DIR/lib/jvm/bin/java" "$ENV_DIR"/lib/jvm/*/bin/java "$ENV_DIR"/jre/bin/java; do
    [[ -x "$c" ]] && { echo "$c"; return 0; }
  done
  return 1
}

if system_java_ok; then
  JAVA_BIN="$(command -v java)"
else
  JAVA_BIN="$(find_private_java)" || {
    echo "No JDK found in $ENV_DIR (looked for java in bin/ and lib/jvm/). Installing it now..." >&2
    export MAMBA_ROOT_PREFIX="$HOME_DIR/mamba"
    "$MM_BIN" install -y -p "$ENV_DIR" -c conda-forge "openjdk=21"
    JAVA_BIN="$(find_private_java)" || die "openjdk was installed but no java executable was found under $ENV_DIR"
  }
fi
JAVA_HOME_DIR="$("$JAVA_BIN" -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java.home = //p' | head -n1 || true)"
[[ -n "$JAVA_HOME_DIR" ]] || die "Could not determine JAVA_HOME from $JAVA_BIN"
export JAVA_HOME="$JAVA_HOME_DIR"
export PATH="$JAVA_HOME/bin:$ENV_DIR/bin:$PATH"
say "Using $(java -version 2>&1 | head -n1)"

# ---------------------------------------------------------------- database
if [[ -n "${DB_URL:-}" ]]; then
  say "Using the database from DB_URL"
  : "${DB_USERNAME:?DB_USERNAME is required with DB_URL}" "${DB_PASSWORD:?DB_PASSWORD is required with DB_URL}"
else
  if $FRESH && [[ -d "$PGDATA" ]]; then
    say "Removing the previous demo database"
    "$ENV_DIR/bin/pg_ctl" -D "$PGDATA" -m immediate stop >/dev/null 2>&1 || true
    rm -rf "$PGDATA" "$HOME_DIR"/geonames-*.done
  fi
  if [[ ! -f "$PGDATA/PG_VERSION" ]]; then
    say "Creating the demo PostgreSQL/PostGIS database"
    "$ENV_DIR/bin/initdb" -D "$PGDATA" -U tripventory --auth=trust --encoding=UTF8 --locale=C >"$LOG_DIR/initdb.log" 2>&1 \
      || { cat "$LOG_DIR/initdb.log" >&2; die "initdb failed"; }
  fi
  say "Starting PostgreSQL on 127.0.0.1:$DB_PORT"
  # No unix socket (avoids macOS path-length limits); loopback only, trust auth, so nothing outside this machine can connect.
  "$ENV_DIR/bin/pg_ctl" -D "$PGDATA" -l "$LOG_DIR/postgres.log" -w \
    -o "-p $DB_PORT -c listen_addresses=127.0.0.1 -c unix_socket_directories= -c fsync=off -c synchronous_commit=off" start >/dev/null \
    || { tail -n 30 "$LOG_DIR/postgres.log" >&2; die "PostgreSQL did not start"; }
  PG_STARTED=true
  if ! "$ENV_DIR/bin/psql" -h 127.0.0.1 -p "$DB_PORT" -U tripventory -d postgres -Atqc "SELECT 1 FROM pg_database WHERE datname='tripventory'" | grep -q 1; then
    "$ENV_DIR/bin/createdb" -h 127.0.0.1 -p "$DB_PORT" -U tripventory tripventory
  fi
  export DB_URL="jdbc:postgresql://127.0.0.1:$DB_PORT/tripventory"
  export DB_USERNAME="tripventory"
  export DB_PASSWORD="demo-local-only"
fi

# ---------------------------------------------------------------- build (Gradle skips what is up to date)
elapsed() { local t=$((SECONDS - $1)); printf '%dm%02ds' $((t / 60)) $((t % 60)); }

if $CLEAN; then
  say "Cleaning stale build output (--clean)"
  ./gradlew --stop >/dev/null 2>&1 || true
  echo "Stopped Gradle daemons."
  # Deleting hundreds of thousands of small files can take minutes (macOS, or a folder synced by iCloud/Dropbox). So each folder is
  # renamed aside (instant) and the real deletion runs in the background; the build starts straight away on a fresh, empty tree.
  TRASH="$HOME_DIR/trash-$$"
  mkdir -p "$TRASH"
  for d in backend/build shared/build composeApp/build androidApp/build build .kotlin; do
    if [[ -e "$d" ]]; then
      echo "Clearing $d (deleting in the background)"
      mv "$d" "$TRASH/$(echo "$d" | tr '/' '_')" || { echo "  rename failed, deleting in place..."; rm -rf "$d"; }
    fi
  done
  (rm -rf "$TRASH" >/dev/null 2>&1 &)
  # Stray copies such as "V1__flight_vertical_slice 2.sql" (macOS Finder/sync duplicates) break Flyway and the build.
  stray="$(find backend/src shared/src composeApp/src -name '* 2.*' 2>/dev/null || true)"
  if [[ -n "$stray" ]]; then
    echo "WARNING: these look like accidental duplicates in the sources; delete them if you did not create them:" >&2
    echo "$stray" >&2
  fi
fi

# Runs one Gradle step. Quiet mode keeps the full output in a log and prints a ticker with the latest task every few seconds, so a
# long first build (dependency downloads, Kotlin/Wasm compilation) is visibly alive; --verbose streams every line instead.
gradle_step() { # description log task...
  local desc="$1" log="$2" started=$SECONDS pid last="" now; shift 2
  say "$desc"
  if $VERBOSE; then
    ./gradlew --console=plain "$@" 2>&1 | tee "$log"
    return "${PIPESTATUS[0]}"
  fi
  ./gradlew --console=plain "$@" >"$log" 2>&1 &
  pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    sleep 5
    now="$(grep -E '^(> Task|Downloading|Download |> Configure)' "$log" 2>/dev/null | tail -n 1 | cut -c1-110 || true)"
    printf '   [%s] %s\n' "$(elapsed "$started")" "${now:-starting Gradle (first run: unpacking the wrapper and resolving dependencies)...}"
  done
  if wait "$pid"; then
    echo "   done in $(elapsed "$started")"
  else
    echo "--- last 60 lines of $log ---" >&2; tail -n 60 "$log" >&2
    die "Gradle step failed (full log: $log). Try: $0 --clean"
  fi
}

mkdir -p "$LOG_DIR"
say "Building (the first build downloads dependencies and takes several minutes; logs in .local/demo/logs/)"
gradle_step "Step 1/2: backend jar" "$LOG_DIR/build-backend.log" :backend:bootJar
gradle_step "Step 2/2: web UI (Kotlin/Wasm - the slow one)" "$LOG_DIR/build-web.log" :composeApp:wasmJsBrowserDevelopmentExecutableDistribution

BACKEND_JAR="$(find "$ROOT_DIR/backend/build/libs" -maxdepth 1 -name 'backend-*.jar' ! -name '*-plain.jar' | head -n 1)"
WEB_DIST_DIR="$ROOT_DIR/composeApp/build/dist/wasmJs/developmentExecutable"
[[ -f "$BACKEND_JAR" ]] || die "Backend jar not found after the build."
[[ -d "$WEB_DIST_DIR" ]] || die "Web distribution not found at $WEB_DIST_DIR."

# ---------------------------------------------------------------- optional: GeoNames city list
if [[ -n "$CITIES" ]]; then
  GN_DIR="$HOME_DIR/geonames"
  MARK="$HOME_DIR/geonames-$CITIES$($CITY_NAMES && echo -names).done"
  if [[ -f "$MARK" ]]; then
    say "City list $CITIES already imported (delete $MARK or use --fresh to redo)"
  else
    mkdir -p "$GN_DIR"
    fetch_gn() { # file
      if [[ -s "$GN_DIR/$1" ]]; then echo "Using downloaded $1"; return; fi
      echo "Downloading $1 from geonames.org ..."
      curl -fL --retry 3 --progress-bar -o "$GN_DIR/$1.part" "https://download.geonames.org/export/dump/$1" && mv "$GN_DIR/$1.part" "$GN_DIR/$1"
    }
    say "Importing the GeoNames city list $CITIES (one-time; logs in .local/demo/logs/geonames-import.log)"
    fetch_gn "$CITIES.zip"
    fetch_gn countryInfo.txt
    if $CITY_NAMES; then
      fetch_gn alternateNamesV2.zip
      ALT_ZIP="$GN_DIR/alternateNamesV2.zip"
    else
      # Canonical names only: an empty alternate-names file keeps the import to a minute or two.
      ALT_ZIP="$GN_DIR/alternateNames-empty.zip"
      if [[ ! -s "$ALT_ZIP" ]]; then
        have zip || die "The 'zip' tool is needed for the quick city import (or pass --city-names to use the full alternate names)."
        : >"$GN_DIR/alternateNamesV2.txt"
        (cd "$GN_DIR" && rm -f alternateNames-empty.zip && zip -q alternateNames-empty.zip alternateNamesV2.txt)
      fi
    fi
    java -jar "$BACKEND_JAR" --spring.profiles.active=local --spring.main.web-application-type=none \
      --tripventory.geonames.import.enabled=true \
      --tripventory.geonames.import.all-countries-path="$GN_DIR/$CITIES.zip" \
      --tripventory.geonames.import.alternate-names-path="$ALT_ZIP" \
      --tripventory.geonames.import.country-info-path="$GN_DIR/countryInfo.txt" >"$LOG_DIR/geonames-import.log" 2>&1 &
    IMPORT_PID=$!
    started=$SECONDS
    while kill -0 "$IMPORT_PID" 2>/dev/null; do
      sleep 5
      printf '   [%s] %s\n' "$(elapsed "$started")" "$(tail -n 1 "$LOG_DIR/geonames-import.log" 2>/dev/null | cut -c1-110)"
    done
    if wait "$IMPORT_PID"; then
      grep -i "GeoNames import completed" "$LOG_DIR/geonames-import.log" | tail -n 1 || true
      : >"$MARK"
    else
      tail -n 40 "$LOG_DIR/geonames-import.log" >&2
      die "The city import failed (log above). The demo still works without it: rerun without --cities."
    fi
  fi
fi

# ---------------------------------------------------------------- run
wait_for() { # url name pid log
  local i
  for i in $(seq 1 360); do
    curl -fsS "$1" >/dev/null 2>&1 && return 0
    kill -0 "$3" 2>/dev/null || { tail -n 40 "$4" >&2; die "$2 stopped before it was ready (log above)."; }
    sleep 0.5
  done
  tail -n 40 "$4" >&2
  die "$2 was not ready after 3 minutes (log above)."
}

say "Starting the backend (loading the demo history on first start)"
SERVER_PORT="$BACKEND_PORT" java -jar "$BACKEND_JAR" --spring.profiles.active=local \
  --tripventory.local.demo-data.enabled=true >"$LOG_DIR/backend.log" 2>&1 &
BACKEND_PID=$!
wait_for "http://127.0.0.1:$BACKEND_PORT/actuator/health" "Backend" "$BACKEND_PID" "$LOG_DIR/backend.log"

say "Starting the web server"
jwebserver -b 127.0.0.1 -p "$WEB_PORT" -d "$WEB_DIST_DIR" -o none >"$LOG_DIR/web.log" 2>&1 &
WEB_PID=$!
wait_for "http://127.0.0.1:$WEB_PORT/" "Web server" "$WEB_PID" "$LOG_DIR/web.log"

FLIGHTS="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/flights" | grep -o '"flightNumber"' | wc -l | tr -d ' ')"
VISITS="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/visits" | grep -o '"geoEntityId"' | wc -l | tr -d ' ')"
grep -i "Local demo data ready" "$LOG_DIR/backend.log" | sed 's/^.*Local demo data ready/Demo data ready/' | tail -n 1 || true

if $SMOKE; then
  (( FLIGHTS >= 50 && VISITS >= 30 )) || die "Smoke check failed: only $FLIGHTS flights and $VISITS visits were loaded (see $LOG_DIR/backend.log)."
  say "Smoke check passed: $FLIGHTS flights, $VISITS visits"
  exit 0
fi

cat <<MSG

  ============================================================
    Tripventory is running with $FLIGHTS flights and $VISITS visits, signed in.

      Open:  http://127.0.0.1:$WEB_PORT/

    Press Ctrl+C to stop everything. Logs: .local/demo/logs/
  ============================================================

MSG
wait "$BACKEND_PID"
