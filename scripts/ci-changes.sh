#!/usr/bin/env bash
# Decides which CI job groups a change can affect.
#   scripts/ci-changes.sh <base>     reads `git diff --name-only --no-renames <base>...HEAD`
#   scripts/ci-changes.sh --stdin    reads newline-separated paths from stdin (used by the table test)
# Prints jvm=, web=, android=, ios=, ui= (true|false), one per line, ready for >> "$GITHUB_OUTPUT".
# Single source of the path rules: docs/architecture/REFACTOR_PLAN.md step 10a. Unknown paths enable everything.
set -eu
root="$(cd "$(dirname "$0")" && pwd)"
if [ "${1:-}" = "--stdin" ]; then
  files="$(cat)"
elif [ -n "${1:-}" ]; then
  # --no-renames lists both the old and the new path of a rename, so neither side can hide a change.
  files="$(git diff --name-only --no-renames "$1"...HEAD)"
else
  echo "usage: $0 <base>|--stdin" >&2; exit 2
fi
# BEGIN map-publication-only routing
# The map publication workflow and its Python diagnostics are control-plane code;
# the required changes job executes the actual map fixture suite and actionlint.
# A simultaneous edit of this classifier is conservative, unless the exact
# tested diff is the initial insertion of this marked block and contains only
# its map diagnostics, their README, and the path-rule regression fixture.
map_paths_present=false; classifier_present=false; scope_known=true
while IFS= read -r path; do
  case "$path" in
    "") ;;
    .github/workflows/map-tiles.yml|scripts/map-tiles/check_oidc_claims.py|scripts/tests/test_map_tiles.py) map_paths_present=true ;;
    scripts/ci-changes.sh) classifier_present=true ;;
    scripts/map-tiles/README.md|scripts/test-ci-changes.sh) ;;
    *) scope_known=false ;;
  esac
done <<EOF3
$files
EOF3
map_filter=true
if [ "$classifier_present" = true ]; then
  map_filter=false
  if [ "$map_paths_present" = true ] && [ "$scope_known" = true ] && [ "$1" != "--stdin" ]; then
    # Fail closed in stdin mode or if this insertion is not the classifier's
    # only change relative to the actual base. An edit of the already-installed
    # block itself never qualifies, because the base then contains the block.
    if git merge-base --is-ancestor "$1" HEAD &&
       git cat-file -e "$1:scripts/ci-changes.sh" 2>/dev/null &&
       cmp -s <(git show "$1:scripts/ci-changes.sh") <(sed '/^# BEGIN map-publication-only routing$/,/^# END map-publication-only routing$/d' "$root/ci-changes.sh"); then
      map_filter=true
    fi
  fi
fi
if [ "$map_filter" = true ] && [ "$map_paths_present" = true ]; then
  files="$(printf '%s\n' "$files" | awk '$0 != ".github/workflows/map-tiles.yml" && $0 != "scripts/map-tiles/check_oidc_claims.py" && $0 != "scripts/tests/test_map_tiles.py" && $0 != "scripts/ci-changes.sh"')"
fi
# END map-publication-only routing
jvm=false; web=false; android=false; ios=false; ui=false
all() { jvm=true; web=true; android=true; ios=true; }
while IFS= read -r f; do
  [ -n "$f" ] || continue
  case "$f" in
    docs/agent/import-review-packets.json|scripts/import-review-packet.py|scripts/tests/test_import_review_packet.py) jvm=true ;; # verify-jvm discovers packet contract tests
    scripts/pr-merge-matrix.py|scripts/tests/test_pr_merge_matrix.py) jvm=true ;; # its exact Python fixture runs in verify-jvm
    # Exact launcher research wiring is verified by the mandatory PR checks and its real config tests.
    .opencode/opencode.jsonc|scripts/research-preflight.py|scripts/tests/test_research_preflight.py|scripts/research-source.py|scripts/tests/test_research_source.py|scripts/preflight-push.sh|scripts/tests/test_preflight_push.py) ;;
    # The read-only worksheet generator is covered by the required context digest; it cannot publish runtime data.
    scripts/bootstrap-experience-candidates.py|scripts/tests/test_bootstrap_experience_candidates.py) ;;
    server-assets/craft/*|scripts/craft/*) ;; # pictures served beside the app and their hand-run generator; no build contains them
    scripts/test-claim-integration.sh) ;; # Backlog Doctor runs this fixture via test-backlog-item.sh
    scripts/tests/test_release_graph.py) ;; # the required agent context digest runs the exact release graph suite
    scripts/model-outcomes.py|scripts/tests/test_model_outcomes.py) jvm=true ;; # verify-jvm runs their exact Python suite; no product inputs
    # This evidence ledger is not a runtime catalogue input. The mandatory changes
    # job runs its exact data integrity, schema and importer fixture checks.
    scripts/data/coordinate-provenance.json) ;;
    scripts/validate-experience-intelligence.py|scripts/tests/test_validate_experience_intelligence.py) jvm=true ;; # JVM static catalogue tests execute the real validator and shipped catalogue; no native or Web inputs
    docs/i18n/requests/*|scripts/tests/test_catalogue_i18n_publish.py|.github/workflows/catalogue-publisher.yml) jvm=true ;; # offline planner tests only
    docs/*|*.md|.github/*TEMPLATE*) ;;                                  # digest check only
    .devcontainer/*|.github/workflows/devcontainer.yml|.github/workflows/pr-preview.yml|.github/workflows/pr-title.yml|.github/workflows/pr-body.yml|.github/workflows/backlog-doctor.yml|.github/workflows/pr-checks.yml|.github/workflows/performance.yml|.github/workflows/preview-runtime-image.yml) ;; # own workflows only
    scripts/backlog-item.sh|scripts/test-backlog-item.sh|scripts/next-packet.py|scripts/tests/test_next_packet.py|scripts/check-digest.sh|scripts/check-flyway-versions.py|scripts/tests/test_flyway_versions.py|scripts/check-pr-body.sh|scripts/test-check-pr-body.sh|scripts/check-claim-only.py|scripts/tests/test_ci_claim_only.py|scripts/ci-failures.sh|scripts/ci-failures.py|scripts/tests/test_ci_failures.py|scripts/next-local.zsh|scripts/tripventory-bootstrap.sh|scripts/next-workflow.sh|scripts/tests/test_next_local.py|scripts/wait-ci.sh|scripts/wait-ci.py|scripts/tests/test_wait_ci.py|scripts/test-wait-ci.sh|scripts/test-ci-changes.sh|scripts/test-check-changed.sh|scripts/test-release-plan.sh|scripts/ci-art-shards.sh|scripts/test-ci-art-shards.sh|scripts/warm-devbox.sh) ;; # checked by digest/changes/own self-tests
    .github/workflows/gcp-iac-check.yml|scripts/validate-gcp-iac.sh|scripts/test-gcp-iac.sh|scripts/generate-gcp-cost-dossier.py) ;; # dedicated GCP IaC workflow
    deploy/gcp/main.tf|deploy/gcp/variables.tf|deploy/gcp/outputs.tf|deploy/gcp/sample.tfvars|deploy/gcp/cost-inputs.json|deploy/gcp/tests/credential_free.tftest.hcl) ;; # dedicated GCP IaC workflow validates these exact inputs
    # Web bundle fingerprints and verifies this cache and runs its Python suite.
    scripts/ci-wasm-cache-key.py|scripts/restore-ci-backend.sh) web=true ;;
    # Pure diagnostics and restore fixtures run in the required changes job.
    scripts/compare-gradle-snapshots.py|scripts/tests/test_compare_gradle_snapshots.py|scripts/tests/test_restore_ci_backend.py) ;;
    # The shard manifest changes the actual browser partition; execute Web E2E for it.
    e2eTest/ci-shards.tsv) web=true ;;
    scripts/tests/test_e2e_shards.py) ;; # the required changes job runs the exact smoke shard contract
    # Continuous performance comparison runs the dedicated Python suite for these exact paths.
    scripts/performance_compare.py|scripts/tests/test_performance_compare.py) ;;
    scripts/e2e-run-metrics.py) web=true ;; # only Web E2E invokes this runner and reporter; the required changes job tests it
    scripts/tests/test_e2e_run_metrics.py) ;; # the required changes job always runs this exact suite
    scripts/ci-reuse.py|scripts/tests/test_ci_reuse.py) ;; # required changes job runs the dedicated suite
    scripts/ci-queue-report.py|scripts/tests/test_ci_queue_report.py) ;; # required changes job tests the standalone read-only diagnostic
    scripts/pr-head-age.py|scripts/tests/test_pr_head_age.py) ;; # the required changes job runs the dedicated suite
    scripts/release-plan.sh) ;; # PR checks owns the planner and runs its real fixture
    scripts/ci-pr-checks.sh) ;; # covered by selector fixtures and PR checks
    scripts/ci-workflow-lint-needed.sh) ;; # required changes job exercises the actual selector
    .github/workflows/gradle-dependency-snapshot.yml) ;; # changes job runs actionlint; the workflow submits from main only
    .github/workflows/wasm-build-comparison.yml) ;; # manual-only diagnostics, syntax covered by the required changes job
    # Screenshot controller/selection and reuse have exact contract tests in the changes job;
    # normal browser smoke does not invoke them. Keep rendering and registry changes conservative.
    scripts/pr-screenshots.py|scripts/request-pr-screenshots.sh|scripts/reuse-screenshot-bundle.sh|scripts/late-screenshot-bundle.sh) ;;
    scripts/publish-evidence.sh|scripts/cancel-superseded-screenshot.sh|scripts/head-screenshot-bundle.sh|scripts/screenshot-views/*.json|.github/workflows/pr-screenshots.yml|.github/workflows/render-pr-screenshots.yml) web=true; ui=true ;;
    scripts/tests/test_pr_screenshots.py|scripts/tests/test_pr_screenshot_workflow.py|scripts/screenshots.sh|scripts/screenshot-access.py|scripts/tests/test_pr_screenshot_access.py|scripts/tests/test_pr_screenshot_owner_field.py) ;; # changes job runs screenshot test modules
    # These pure shell fixtures run via Python discovery in verify-jvm. The
    # scripts under test keep their own JVM/Web rules below.
    scripts/test-check-help.sh|scripts/test-run-local-demo-options.sh) jvm=true ;;
    scripts/i18n/catalogue_i18n.py|scripts/i18n/google_catalogue.py|scripts/i18n/publish_requests.py) jvm=true ;; # catalogue translator; verify-jvm exercises the Python suite and catalogue checks
    scripts/import-geonames.sh|scripts/tests/test_import_geonames_cli.py) jvm=true ;; # standalone PostGIS importer, not a platform build input
    scripts/tests/test_privacy_scan.py) ;; # the mandatory context digest step already runs this exact suite
    scripts/tests/test_preflight.py) ;; # the mandatory context digest step already runs this exact suite
    scripts/preflight.sh|scripts/preflight.py) jvm=true ;;
    scripts/owner-decision-doctor.py) ;; # Backlog Doctor runs this exact checker for every PR
    scripts/check.sh|scripts/data-doctor.py|scripts/validate-coordinate-provenance.py) jvm=true; web=true ;; # preserve the local selector’s Gradle fallback
    scripts/golden-art-packet.py|scripts/tests/test_golden_art_packet.py) ;; # covered by agent context digest
    # The independent fixture comparator is exercised by the JVM script suite.
    scripts/compare-fixture-art.sh) jvm=true ;;
    scripts/place-art.sh|scripts/check-changed.sh|scripts/generate-art-registry.py|scripts/tests/*) jvm=true ;;
    # Protected-main admission does not start a preview; its fixture runs in verify-jvm.
    scripts/preview-main-preflight.sh|scripts/preview-main-admission.sh) jvm=true ;;
    scripts/import-airline-extra-marks.py) jvm=true ;; # standalone maintainer importer; airline brand workflow still verifies the pack
    scripts/run-web-e2e.sh|scripts/run-local-demo.sh|scripts/start-codespaces-preview.sh|scripts/preview-*.sh|scripts/lib/local-postgis.sh) jvm=true; web=true ;;
    scripts/run-ios-xcode-tests.sh) ios=true ;;
    .github/workflows/ci.yml)
      # A path-only caller cannot prove isolation. In git mode compare the exact
      # tested revisions; any unrecognized scope must select every platform.
      scope=all
      if [ "$1" != "--stdin" ]; then
        scope="$(python3 "$root/ci-workflow-scope.py" "$1")" || scope=all
      fi
      for group in ${scope:-all}; do
        case "$group" in
          jvm) jvm=true ;;
          web) web=true ;;
          android) android=true ;;
          ios) ios=true ;;
          *) all ;;
        esac
      done
      ;;
    e2eTest/build.gradle.kts) web=true ;; # Web bundle/E2E module build configuration only
    backend/build.gradle.kts) jvm=true; web=true ;; # backend module build/test configuration; no native dependency
    *.gradle.kts|gradle/*|gradle.properties|.github/workflows/*|scripts/*) all ;; # build and CI plumbing
    # Owner decision 2026-12-14: PRs run iOS only on iOS-specific or build/workflow changes; common KMP changes are verified on iOS nightly.
    shared/src/commonTest/*|shared/src/jvmTest/*) jvm=true ;;
    shared/src/iosMain/*) jvm=true; ios=true ;;
    shared/*) jvm=true; web=true; android=true ;;
    composeApp/src/jvmMain/*|composeApp/src/jvmTest/*|composeApp/src/commonTest/*) jvm=true ;;
    composeApp/src/commonMain/*) jvm=true; web=true; android=true; ui=true ;;
    composeApp/src/androidMain/*) jvm=true; android=true; ui=true ;;
    androidApp/*) jvm=true; android=true ;;
    composeApp/src/iosMain/*) jvm=true; ios=true; ui=true ;;
    iosApp/*) jvm=true; ios=true ;;
    # Browser test Kotlin is compiled and executed by the Web jobs, not verifyJvm.
    e2eTest/src/test/kotlin/*.kt) web=true; ui=true ;;
    composeApp/src/wasmJsMain/*|e2eTest/*) jvm=true; web=true; ui=true ;;
    # JVM verification owns backend Kotlin tests; Web packages the production Boot JAR.
    backend/src/test/kotlin/*.kt) jvm=true ;;
    backend/*) jvm=true; web=true ;;
    catalogue-art/places/production/*|catalogue-art/fixtures/*|catalogue-art/manifest.json) jvm=true ;;
    catalogue-art/*) ;; # verified by changes (generate-art-registry.py --check) + validate-place-art
    *) all ;;                                                           # unknown: fail safe
  esac
done <<EOF2
$files
EOF2
printf 'jvm=%s\nweb=%s\nandroid=%s\nios=%s\nui=%s\n' "$jvm" "$web" "$android" "$ios" "$ui"
