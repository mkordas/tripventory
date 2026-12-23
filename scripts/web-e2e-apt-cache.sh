#!/usr/bin/env bash
# Cache downloadable packages, not installed system state. APT still installs its exact dependencies.
set -euo pipefail

cache=${2:?APT cache directory}
archives=/var/cache/apt/archives
shopt -s nullglob
case "${1:-}" in
  restore)
    [[ -d "$cache" && ! -L "$cache" ]] || exit 0
    for deb in "$cache"/*.deb; do
      [[ -f "$deb" && ! -L "$deb" && "${deb##*/}" =~ ^[A-Za-z0-9._+%~-]+[.]deb$ ]] || continue
      package="$(dpkg-deb -f "$deb" Package 2>/dev/null)" || continue
      version="$(dpkg-deb -f "$deb" Version 2>/dev/null)" || continue
      [[ "$package" =~ ^[a-z0-9][a-z0-9+.-]+$ && "$version" =~ ^[0-9][a-zA-Z0-9.+:~_-]*$ ]] || continue
      digest="$(sha256sum <"$deb")"; digest=${digest%% *}
      metadata="$(apt-cache show "$package=$version" 2>/dev/null)" || continue
      grep -qx "SHA256: $digest" <<<"$metadata" || continue
      sudo install -m 0644 -- "$deb" "$archives/${deb##*/}"
    done
    ;;
  save)
    mkdir -p -- "$cache"
    [[ ! -L "$cache" ]] || exit 1
    found=false
    for deb in "$archives"/*.deb; do
      [[ -f "$deb" && ! -L "$deb" ]] || continue
      install -m 0644 -- "$deb" "$cache/${deb##*/}"
      found=true
    done
    printf 'available=%s\n' "$found" >>"${GITHUB_OUTPUT:?}"
    ;;
  *) exit 2 ;;
esac
