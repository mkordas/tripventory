#!/usr/bin/env bash
# Table test for scripts/ci-changes.sh. Each case: name | expected "jvm web android ios ui" | newline-separated files.
# Written before the script; run it locally and in CI (the `changes` job).
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"
fail=0

run_case() { # name expected files
  local name="$1" expected="$2" files="$3" out got
  out="$(printf '%s' "$files" | bash "$root/scripts/ci-changes.sh" --stdin)" || { echo "FAIL $name: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  keys="$(printf '%s\n' "$out" | sed -E 's/=.*//' | paste -sd' ' -)"
  if [ "$keys" != "jvm web android ios ui" ]; then echo "FAIL $name: keys '$keys'"; fail=1; return; fi
  if [ "$got" = "$expected" ]; then echo "ok   $name"; else echo "FAIL $name: expected '$expected' got '$got'"; fail=1; fi
}

#        name                 jvm   web   android ios   ui
run_case "empty diff"         "false false false false false" ""
run_case "docs only"          "false false false false false" $'docs/architecture/REFACTOR_PLAN.md\nREADME.md\nAGENTS.md\n.github/PULL_REQUEST_TEMPLATE.md'
run_case "nested markdown"    "false false false false false" $'backend/README.md'
run_case "backend"            "true true false false false"   $'backend/src/main/kotlin/A.kt'
run_case "backend resource"   "true true false false false"   $'backend/src/main/resources/catalogue/x.tsv'
run_case "shared"             "true true true false false"    $'shared/src/commonMain/kotlin/A.kt'
run_case "shared tests only"  "true false false false false"  $'shared/src/commonTest/kotlin/ATest.kt\nshared/src/jvmTest/kotlin/BTest.kt'
run_case "compose jvm + test" "true false false false false"  $'composeApp/src/jvmMain/kotlin/A.kt\ncomposeApp/src/jvmTest/kotlin/ATest.kt\ncomposeApp/src/commonTest/kotlin/CTest.kt'
run_case "compose common"     "true true true false true"     $'composeApp/src/commonMain/kotlin/App.kt'
run_case "compose resources"  "true true true false true"     $'composeApp/src/commonMain/composeResources/files/x.bin'
run_case "androidMain"        "true false true false true"    $'composeApp/src/androidMain/kotlin/A.kt'
run_case "androidApp"         "true false true false false"   $'androidApp/src/main/AndroidManifest.xml'
run_case "iosMain"            "true false false true true"    $'composeApp/src/iosMain/kotlin/A.kt'
run_case "iosApp"             "true false false true false"   $'iosApp/Tripventory/App.swift'
run_case "wasmJsMain"         "true true false false true"    $'composeApp/src/wasmJsMain/kotlin/A.kt'
run_case "e2eTest"            "true true false false true"    $'e2eTest/src/test/kotlin/A.kt'
run_case "module gradle.kts"  "true true true true false"     $'backend/build.gradle.kts'
run_case "settings gradle"    "true true true true false"     $'settings.gradle.kts'
run_case "version catalog"    "true true true true false"     $'gradle/libs.versions.toml'
run_case "screenshot manifest" "false true false false true" "scripts/screenshot-views/new-view.json"
run_case "screenshot planner" "false true false false true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/pr-screenshots.py'
run_case "screenshot publisher" "false true false false true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/publish-evidence.sh'
run_case "screenshot requester" "false true false false true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/request-pr-screenshots.sh'
run_case "screenshot bundle reuse" "false true false false true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/reuse-screenshot-bundle.sh'
run_case "screenshot workflow" "false true false false true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
.github/workflows/pr-screenshots.yml'
run_case "screenshot contract tests only" "false false false false false"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/tests/test_pr_screenshots.py\nscripts/tests/test_pr_screenshot_workflow.py'
run_case "screenshot plus iOS" "true true false true true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/pr-screenshots.py\nshared/src/iosMain/kotlin/A.kt'
run_case "screenshot plus Android" "true true true false true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/publish-evidence.sh\nandroidApp/src/main/AndroidManifest.xml'
run_case "screenshot plus core workflow" "true true true true true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/pr-screenshots.py\n.github/workflows/ci.yml'
run_case "screenshot plus unknown script" "true true true true true"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/pr-screenshots.py\nscripts/new-unclassified-tool.sh'
run_case "classifier edit" "true true true true false"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/ci-changes.sh'
run_case "shared iOS" "true false false true false"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
shared/src/iosMain/kotlin/Platform.kt'
run_case "unknown workflow" "true true true true false"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
.github/workflows/new-unclassified.yml'
run_case "other Python test" "true false false false false"       "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
scripts/tests/test_data_doctor.py'
run_case "workflow edit"      "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/import-geonames.sh'
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check.sh\nscripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/fixtures/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
run_case "art shard content"  "false false false false false" $'catalogue-art/places/unesco/01/unesco-0001.svg\ncatalogue-art/briefs/unesco-01.tsv'
run_case "unknown path"       "true true true true false"     $'gradle.properties'
run_case "docs + backend"     "true true false false false"   $'docs/x.md\nbackend/src/A.kt'
run_case "android + ios"      "true false true true true"     $'composeApp/src/androidMain/A.kt\niosApp/B.swift'
run_case "android + web"      "true true true false true"     $'androidApp/A.kt\ne2eTest/B.kt'
run_case "docs + workflow"    "true true true true false"     $'docs/x.md\n.github/workflows/ci.yml'
run_case "path with spaces"   "true false true false false"   $'androidApp/src/My File.kt'

# Real git: rename (old and new path both count), empty diff, docs-only, three-dot base.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
mkdir -p "$tmp/docs" "$tmp/composeApp/src/androidMain" "$tmp/composeApp/src/commonMain"
echo a > "$tmp/docs/a.md"; echo b > "$tmp/composeApp/src/androidMain/B.kt"
git_run add -A; git_run commit -q -m base
base="$(git_run rev-parse HEAD)"

check_git() { # name expected
  local out got
  out="$(cd "$tmp" && bash "$root/scripts/ci-changes.sh" "$base")" || { echo "FAIL $1: script error"; fail=1; return; }
  got="$(printf '%s\n' "$out" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected '$2' got '$got'"; fail=1; fi
}
check_git "git: empty diff" "false false false false false"
echo more >> "$tmp/docs/a.md"; git_run commit -qam docs
check_git "git: docs only" "false false false false false"
git_run mv composeApp/src/androidMain/B.kt composeApp/src/commonMain/B.kt; git_run commit -qm rename
check_git "git: rename android->common" "true true true false true"
git_run checkout -q -b side "$base"; git_run mv docs/a.md docs/c.md; git_run commit -qm docrename
git_run checkout -q main; git_run reset -q --hard "$base"; git_run merge -q --ff-only side 2>/dev/null
check_git "git: docs rename" "false false false false false"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
