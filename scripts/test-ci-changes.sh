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
run_case "map publication diagnostics only" "false false false false false" $'scripts/map-tiles/check_oidc_claims.py\nscripts/tests/test_map_tiles.py\n.github/workflows/map-tiles.yml'
run_case "map diagnostics plus product country index" "true true true false true" $'scripts/map-tiles/check_oidc_claims.py\ncomposeApp/src/commonMain/composeResources/files/map/offline_countries.json'
run_case "map diagnostics plus native source" "true false false true true" $'scripts/tests/test_map_tiles.py\ncomposeApp/src/iosMain/kotlin/Map.kt'
run_case "map diagnostics plus unclassified generator remains full" "true true true true false" $'scripts/map-tiles/check_oidc_claims.py\nscripts/map-tiles/pack.py'
run_case "map diagnostics unknown neighbor remains full" "true true true true false" $'scripts/map-tiles/check_oidc_claims.py\nscripts/map-tiles/other.py'
run_case "classifier with maps cannot prove exact insertion in stdin mode" "true true true true false" $'scripts/ci-changes.sh\nscripts/map-tiles/check_oidc_claims.py\n.github/workflows/map-tiles.yml'
run_case "Experience validator only" "true false false false false" $'scripts/validate-experience-intelligence.py\nscripts/tests/test_validate_experience_intelligence.py'
run_case "Experience validator plus backend" "true true false false false" $'scripts/validate-experience-intelligence.py\nbackend/src/main/kotlin/A.kt'
run_case "Experience validator plus iOS" "true false false true false" $'scripts/tests/test_validate_experience_intelligence.py\niosApp/App.swift'
run_case "Experience validator unknown neighbor" "true true true true false" $'scripts/validate-experience-intelligence.py\nscripts/new-experience-tool.py'
run_case "English translation requests" "true false false false false" "docs/i18n/requests/airport-knowledge-i18n/top-051-100/facts.tsv"
run_case "Protected publisher tooling" "true false false false false" $'scripts/i18n/publish_requests.py\n.github/workflows/catalogue-publisher.yml'
run_case "Google catalogue translation tooling" "true false false false false" $'scripts/i18n/google_catalogue.py\nscripts/tests/test_catalogue_i18n_google.py'
run_case "catalogue translation tooling only" "true false false false false" $'scripts/i18n/catalogue_i18n.py\nscripts/tests/test_catalogue_i18n.py'
run_case "catalogue translation tooling with native input keeps native build" "true false false true false" $'scripts/i18n/catalogue_i18n.py\niosApp/App.swift'
run_case "catalogue translator does not exempt unknown adjacent tooling" "true true true true false" $'scripts/i18n/catalogue_i18n.py\nscripts/i18n/other.py'
run_case "Ready bundle restoration" "false true false false false" "scripts/restore-ci-backend.sh"
run_case "Gradle snapshot comparison and restore tests" "false false false false false" $'scripts/compare-gradle-snapshots.py\nscripts/tests/test_compare_gradle_snapshots.py\nscripts/tests/test_restore_ci_backend.py'
run_case "Restore plus native" "true true true true false" $'scripts/restore-ci-backend.sh\nandroidApp/src/main/AndroidManifest.xml\niosApp/App.swift'
run_case "pictures of vehicles only" "false false false false false" $'server-assets/craft/manifest.json\nscripts/craft/render-craft.py'
run_case "Wasm cache helper only" "false true false false false" $'scripts/ci-wasm-cache-key.py'
run_case "Wasm cache helper mixed with Android" "true true true false false" $'scripts/ci-wasm-cache-key.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "Wasm cache helper mixed with iOS" "true true false true false" $'scripts/ci-wasm-cache-key.py\niosApp/App.swift'
run_case "CI evidence reuse helper only" "false false false false false" $'scripts/ci-reuse.py\nscripts/tests/test_ci_reuse.py'
run_case "claim verifier and regression only" "false false false false false" $'scripts/check-claim-only.py\nscripts/tests/test_ci_claim_only.py'
run_case "claim verifier plus product change" "true true true false true" $'scripts/check-claim-only.py\ncomposeApp/src/commonMain/kotlin/Example.kt'
run_case "claim verifier unknown adjacent tooling fails safe" "true true true true false" $'scripts/check-claim-only.py\nscripts/unknown-claim-helper.py'
run_case "queue diagnostic only" "false false false false false" $'scripts/ci-queue-report.py\nscripts/tests/test_ci_queue_report.py'
run_case "queue diagnostic with Android" "true false true false false" $'scripts/ci-queue-report.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "screenshot canceller only" "false true false false true" "scripts/cancel-superseded-screenshot.sh"
run_case "E2E metrics fixture only" "false false false false false" "scripts/tests/test_e2e_run_metrics.py"
run_case "E2E metrics fixture with Android" "true false true false false" $'scripts/tests/test_e2e_run_metrics.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "E2E metrics fixture with iOS and browser" "true true false true true" $'scripts/tests/test_e2e_run_metrics.py\nshared/src/iosMain/kotlin/Platform.kt\ne2eTest/src/test/kotlin/A.kt'
run_case "E2E metrics fixture with unrecognized neighboring script" "true true true true false" $'scripts/tests/test_e2e_run_metrics.py\nscripts/e2e-run-metrics-experimental.py'
run_case "E2E metrics launcher uses Web only" "false true false false false" "scripts/e2e-run-metrics.py"
run_case "E2E metrics launcher plus its isolated fixture still uses Web only" "false true false false false" $'scripts/e2e-run-metrics.py\nscripts/tests/test_e2e_run_metrics.py'
run_case "E2E metrics launcher does not suppress iOS or Android product checks" "true true true true false" $'scripts/e2e-run-metrics.py\niosApp/App.swift\nandroidApp/src/main/AndroidManifest.xml'
run_case "E2E metrics launcher does not exempt unknown adjacent tooling" "true true true true false" $'scripts/e2e-run-metrics.py\nscripts/unknown-e2e-runner.py'
run_case "unrecognized neighboring metrics fixture" "true false false false false" "scripts/tests/test_e2e_run_metrics_experimental.py"
run_case "Wasm cache fixture only" "true false false false false" $'scripts/tests/test_ci_wasm_cache_key.py'
run_case "release graph fixture only uses required digest" "false false false false false" "scripts/tests/test_release_graph.py"
run_case "release graph fixture with Android preserves its build" "true false true false false" $'scripts/tests/test_release_graph.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "unrecognized neighboring release fixture is not exempt" "true false false false false" "scripts/tests/test_release_graph_experiment.py"
run_case "model tooling mixed with release fixture keeps JVM tests" "true false false false false" $'scripts/model-outcomes.py\nscripts/tests/test_model_outcomes.py\nscripts/tests/test_release_graph.py'
run_case "report tooling still respects a real iOS change" "true false false true false" $'scripts/model-outcomes.py\niosApp/TripventoryUITests/Example.swift'
run_case "unknown neighboring reporting implementation remains fail safe" "true true true true false" $'scripts/model-outcomes.py\nscripts/model-outcomes-data.py'
run_case "empty diff"         "false false false false false" ""
run_case "Coordinate provenance sidecar only" "false false false false false" "scripts/data/coordinate-provenance.json"
run_case "Coordinate evidence and status only" "false false false false false" $'scripts/data/coordinate-provenance.json\ndocs/implementation/status/TV-1018.md'
run_case "Coordinate evidence plus real catalogue records" "true true false false false" $'scripts/data/coordinate-provenance.json\nbackend/src/main/resources/catalogue/sets/world-icons.tsv'
run_case "Coordinate evidence plus unknown ledger" "true true true true false" $'scripts/data/coordinate-provenance.json\nscripts/data/new-coordinate-ledger.json'
run_case "docs only"          "false false false false false" $'docs/architecture/REFACTOR_PLAN.md\nREADME.md\nAGENTS.md\n.github/PULL_REQUEST_TEMPLATE.md'
run_case "import review packet tool only" "true false false false false" $'scripts/import-review-packet.py'
run_case "import review packet manifest only" "true false false false false" $'docs/agent/import-review-packets.json'
run_case "import review packet unit tests only" "true false false false false" $'scripts/tests/test_import_review_packet.py'
run_case "import review packet plus browser test" "true true false false true" $'docs/agent/import-review-packets.json\nscripts/import-review-packet.py\nscripts/tests/test_import_review_packet.py\ne2eTest/src/test/kotlin/io/tripventory/e2e/UnescoWebE2ETest.kt'
run_case "import review packet plus native edits" "true false true true false" $'scripts/import-review-packet.py\nandroidApp/src/main/AndroidManifest.xml\niosApp/Tripventory/App.swift'
run_case "merge matrix diagnostic only" "true false false false false" "scripts/pr-merge-matrix.py"
run_case "merge matrix fixture only" "true false false false false" "scripts/tests/test_pr_merge_matrix.py"
run_case "merge matrix plus web test" "true true false false true" $'scripts/pr-merge-matrix.py\ne2eTest/src/test/kotlin/io/tripventory/e2e/UnescoWebE2ETest.kt'
run_case "merge matrix plus iOS change" "true false false true false" $'scripts/pr-merge-matrix.py\nshared/src/iosMain/kotlin/A.kt'
run_case "unknown merge matrix sibling" "true true true true false" $'scripts/pr-merge-matrix.py\nscripts/pr-merge-matrix-experimental.py'
run_case "nested markdown"    "false false false false false" $'backend/README.md'
run_case "backend"            "true true false false false"   $'backend/src/main/kotlin/A.kt'
run_case "backend Kotlin test only" "true false false false false" $'backend/src/test/kotlin/io/tripventory/timeline/OnThisDayIntegrationTest.kt'
run_case "backend Kotlin test plus production" "true true false false false" $'backend/src/test/kotlin/io/tripventory/timeline/OnThisDayIntegrationTest.kt\nbackend/src/main/kotlin/A.kt'
run_case "backend Kotlin test plus browser test" "true true false false true" $'backend/src/test/kotlin/A.kt\ne2eTest/src/test/kotlin/B.kt'
run_case "backend similar test source path" "true true false false false" $'backend/src/testFixtures/kotlin/SharedFixture.kt'
run_case "backend non-Kotlin test fixture" "true true false false false" $'backend/src/test/resources/fixture.json'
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
run_case "Web smoke shard table only" "false true false false false" "e2eTest/ci-shards.tsv"
run_case "Pure Web smoke shard contract fixture" "false false false false false" "scripts/tests/test_e2e_shards.py"
run_case "Web smoke shard table and backend change" "true true false false false" $'e2eTest/ci-shards.tsv\nbackend/src/main/kotlin/A.kt'
run_case "Web smoke shard contract and native change" "true false false true false" $'scripts/tests/test_e2e_shards.py\niosApp/App.swift'
run_case "Neighboring Web smoke shard table" "true true false false true" "e2eTest/ci-shards-experimental.tsv"
run_case "E2E module Gradle only" "false true false false false" "e2eTest/build.gradle.kts"
run_case "E2E module Gradle and iOS" "true true false true false" $'e2eTest/build.gradle.kts\niosApp/App.swift'
run_case "unknown E2E Gradle sibling" "true true true true false" "e2eTest/extra.gradle.kts"
run_case "E2E Kotlin test only" "false true false false true" $'e2eTest/src/test/kotlin/io/tripventory/e2e/ExampleWebE2ETest.kt'
run_case "E2E Kotlin plus backend" "true true false false true" $'e2eTest/src/test/kotlin/A.kt\nbackend/src/main/kotlin/B.kt'
run_case "E2E Kotlin plus Android" "true true true false true" $'e2eTest/src/test/kotlin/A.kt\nandroidApp/src/main/AndroidManifest.xml'
run_case "E2E non-Kotlin fixture" "true true false false true" $'e2eTest/src/test/resources/fixture.json'
run_case "backend module gradle.kts" "true true false false false" $'backend/build.gradle.kts'
run_case "backend gradle plus native iOS" "true true false true false" $'backend/build.gradle.kts\niosApp/App.swift'
run_case "unknown backend gradle script" "true true true true false" $'backend/extra.gradle.kts'
run_case "root build remains all platforms" "true true true true false" $'build.gradle.kts'
run_case "settings gradle"    "true true true true false"     $'settings.gradle.kts'
run_case "version catalog"    "true true true true false"     $'gradle/libs.versions.toml'
run_case "screenshot manifest" "false true false false true" "scripts/screenshot-views/new-view.json"
run_case "screenshot planner" "false false false false false" $'scripts/pr-screenshots.py'
run_case "screenshot publisher" "false true false false true" $'scripts/publish-evidence.sh'
run_case "screenshot requester" "false false false false false" $'scripts/request-pr-screenshots.sh'
run_case "screenshot bundle reuse" "false false false false false" $'scripts/reuse-screenshot-bundle.sh'
run_case "late screenshot bundle reuse" "false false false false false" $'scripts/late-screenshot-bundle.sh'
run_case "screenshot workflow" "false true false false true" $'.github/workflows/pr-screenshots.yml'
run_case "screenshot renderer" "false true false false true" ".github/workflows/render-pr-screenshots.yml"
run_case "screenshot HEAD bundle" "false true false false true" "scripts/head-screenshot-bundle.sh"
run_case "exact screenshot infrastructure batch" "false false false false false" $'docs/architecture/SCREENSHOT_REGISTRY.md\nscripts/pr-screenshots.py\nscripts/request-pr-screenshots.sh\nscripts/reuse-screenshot-bundle.sh\nscripts/tests/test_pr_screenshots.py\nscripts/tests/test_pr_screenshot_workflow.py'
run_case "screenshot controller plus backend" "true true false false false" $'scripts/request-pr-screenshots.sh\nbackend/src/main/kotlin/Service.kt'
run_case "screenshot controller plus Android" "true false true false false" $'scripts/pr-screenshots.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "screenshot controller plus Compose" "true true true false true" $'scripts/reuse-screenshot-bundle.sh\ncomposeApp/src/commonMain/kotlin/Screen.kt'
run_case "screenshot controller plus E2E" "false true false false true" $'scripts/request-pr-screenshots.sh\ne2eTest/src/test/kotlin/Scenario.kt'
run_case "screenshot contract tests only" "false false false false false" $'scripts/tests/test_pr_screenshots.py\nscripts/tests/test_pr_screenshot_workflow.py'
run_case "screenshot ownership fixture only" "false false false false false" "scripts/tests/test_pr_screenshot_owner_field.py"
run_case "screenshot owner fix runs dedicated tooling contract" "false false false false false" $'scripts/tests/test_pr_screenshot_owner_field.py\nscripts/pr-screenshots.py'
run_case "screenshot ownership fixture does not suppress Android" "true false true false false" $'scripts/tests/test_pr_screenshot_owner_field.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "unknown neighboring screenshot test is still verified" "true false false false false" "scripts/tests/test_screenshot_owner_field_extra.py"
run_case "screenshot plus iOS" "true false false true false" $'scripts/pr-screenshots.py\nshared/src/iosMain/kotlin/A.kt'
run_case "screenshot plus Android" "true true true false true" $'scripts/publish-evidence.sh\nandroidApp/src/main/AndroidManifest.xml'
run_case "screenshot plus core workflow" "true true true true false" $'scripts/pr-screenshots.py\n.github/workflows/ci.yml'
run_case "screenshot plus unknown script" "true true true true false" $'scripts/pr-screenshots.py\nscripts/new-unclassified-tool.sh'
run_case "PR checks selector only" "false false false false false" "scripts/ci-pr-checks.sh"
run_case "classifier edit" "true true true true false" $'scripts/ci-changes.sh'
run_case "shared iOS" "true false false true false" $'shared/src/iosMain/kotlin/Platform.kt'
run_case "Top 1000 research script only" "false false false false false" "docs/research/top-1000/ci.sh"
run_case "Top 1000 research script and rating validator" "false false false false false" $'docs/research/top-1000/ci.sh\ndocs/research/top-1000/validate_ratings.py\nscripts/next-workflow.sh\n.agents/skills/next/SKILL.md'
run_case "Top 1000 research script plus published data" "true true false false false" $'docs/research/top-1000/ci.sh\nbackend/src/main/resources/catalogue/candidate-preview.tsv'
run_case "Top 1000 research script plus native iOS" "true false false true false" $'docs/research/top-1000/ci.sh\niosApp/App.swift'
run_case "unknown workflow" "true true true true false" $'.github/workflows/new-unclassified.yml'
run_case "privacy scanner fixture only uses required digest" "false false false false false" "scripts/tests/test_privacy_scan.py"
run_case "privacy scanner fixture beside a native change" "true false true false false" $'scripts/tests/test_privacy_scan.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "unknown neighboring privacy fixture still uses JVM" "true false false false false" "scripts/tests/test_privacy_scan_extra.py"
run_case "preflight fixture only uses required digest" "false false false false false" "scripts/tests/test_preflight.py"
run_case "preflight fixture beside a native change" "true false true false false" $'scripts/tests/test_preflight.py\nandroidApp/src/main/AndroidManifest.xml'
run_case "unknown neighboring fixture still uses JVM" "true false false false false" "scripts/tests/test_preflight_extra.py"
run_case "protected-main preflight launcher only" "true false false false false" "scripts/preview-main-preflight.sh"
run_case "supplemental airline importer alone keeps JVM and no browser or native builds" "true false false false false" "scripts/import-airline-extra-marks.py"
run_case "supplemental airline importer plus changed native source still builds Android" "true false true false true" $'scripts/import-airline-extra-marks.py\ncomposeApp/src/androidMain/kotlin/Platform.kt'
run_case "unknown neighboring airline importer retains broad checks" "true true true true false" "scripts/import-airline-extra-marks-experimental.py"
run_case "protected-main admission only" "true false false false false" "scripts/preview-main-admission.sh"
run_case "protected-main scripts plus their JVM fixture" "true false false false false" $'scripts/preview-main-preflight.sh\nscripts/preview-main-admission.sh\nscripts/tests/test_preview_main_admission.py'
run_case "protected-main admission plus browser E2E" "true true false false true" $'scripts/preview-main-admission.sh\ne2eTest/src/test/kotlin/A.kt'
run_case "protected-main preflight plus Android" "true false true false false" $'scripts/preview-main-preflight.sh\nandroidApp/src/main/AndroidManifest.xml'
run_case "protected-main preflight plus unclassified preview sibling" "true true false false false" $'scripts/preview-main-preflight.sh\nscripts/preview-main-experimental.sh'
run_case "preflight tooling" "true false false false false" $'scripts/preflight.sh\nscripts/preflight.py\nscripts/tests/test_preflight.py'
run_case "performance comparator only" "false false false false false" $'scripts/performance_compare.py'
run_case "performance comparator test only" "false false false false false" $'scripts/tests/test_performance_compare.py'
run_case "performance comparator PR exact scope" "false false false false false" $'scripts/performance_compare.py\nscripts/tests/test_performance_compare.py'
run_case "performance comparator plus backend" "true true false false false" $'scripts/performance_compare.py\nscripts/tests/test_performance_compare.py\nbackend/src/main/kotlin/A.kt'
run_case "performance comparator plus shared" "true true true false false" $'scripts/performance_compare.py\nshared/src/commonMain/kotlin/A.kt'
run_case "performance comparator plus native" "true false true true false" $'scripts/tests/test_performance_compare.py\nandroidApp/src/main/AndroidManifest.xml\niosApp/Tripventory/App.swift'
run_case "sibling performance script fails safe" "true true true true false" $'scripts/performance_compare.py\nscripts/performance_compare_experimental.py'
run_case "other Python test" "true false false false false" $'scripts/tests/test_data_doctor.py'
run_case "release planner only" "false false false false false" "scripts/release-plan.sh"
run_case "release planner plus backend" "true true false false false" $'scripts/release-plan.sh\nbackend/src/main/kotlin/A.kt'
run_case "unclassified release sibling fails safe" "true true true true false" $'scripts/release-plan.sh\nscripts/release-plan-experimental.sh'
run_case "dependency snapshot workflow only" "false false false false false" ".github/workflows/gradle-dependency-snapshot.yml"
run_case "dependency snapshot mixed with native" "true false true true false" $'.github/workflows/gradle-dependency-snapshot.yml\nandroidApp/src/main/AndroidManifest.xml\niosApp/Tripventory/App.swift'
run_case "neighboring dependency workflow fails safe" "true true true true false" ".github/workflows/gradle-dependency-update.yml"
run_case "workflow-lint selector only" "false false false false false" $'scripts/ci-workflow-lint-needed.sh'
run_case "workflow-lint selector plus Android" "true false true false false" $'scripts/ci-workflow-lint-needed.sh\nandroidApp/src/main/AndroidManifest.xml'
run_case "GCP IaC workflow only" "false false false false false" ".github/workflows/gcp-iac-check.yml"
run_case "GCP IaC scripts only" "false false false false false" $'scripts/validate-gcp-iac.sh\nscripts/test-gcp-iac.sh\nscripts/generate-gcp-cost-dossier.py'
run_case "GCP IaC scripts plus Android" "true false true false false" $'scripts/validate-gcp-iac.sh\nandroidApp/src/main/AndroidManifest.xml'
run_case "GCP IaC inputs use dedicated workflow" "false false false false false" $'deploy/gcp/main.tf\ndeploy/gcp/variables.tf\ndeploy/gcp/outputs.tf\ndeploy/gcp/sample.tfvars\ndeploy/gcp/cost-inputs.json'
run_case "GCP IaC inputs plus Web" "true true false false true" $'deploy/gcp/main.tf\ncomposeApp/src/wasmJsMain/kotlin/Main.kt'
run_case "GCP IaC mock plan fixture uses dedicated workflow" "false false false false false" "deploy/gcp/tests/credential_free.tftest.hcl"
run_case "unknown neighboring IaC fixture fails safe" "true true true true false" "deploy/gcp/tests/unrecognized.tftest.hcl"
run_case "unknown deployment input fails safe" "true true true true false" "deploy/gcp/unknown.sh"
run_case "head age reporter only" "false false false false false" "scripts/pr-head-age.py"
run_case "head age fixtures only" "false false false false false" "scripts/tests/test_pr_head_age.py"
run_case "head age with iOS" "true false false true false" $'scripts/pr-head-age.py\nshared/src/iosMain/kotlin/A.kt'
run_case "unknown sibling of head age reporter" "true true true true false" $'scripts/pr-head-age.py\nscripts/pr-head-age-experimental.py'
run_case "workflow edit"      "true true true true false"     $'.github/workflows/ci.yml'
run_case "non-ci workflow"    "false false false false false" $'.github/workflows/devcontainer.yml\n.github/workflows/pr-title.yml\n.github/workflows/pr-body.yml\n.github/workflows/backlog-doctor.yml\n.github/workflows/pr-preview.yml\n.github/workflows/performance.yml\n.github/workflows/preview-runtime-image.yml'
run_case "devcontainer only"  "false false false false false" $'.devcontainer/Dockerfile\n.devcontainer/devcontainer.json'
run_case "scripts edit"       "true true true true false"     $'scripts/unclassified-source.sh'
run_case "fixture comparator isolated" "true false false false false" $'scripts/compare-fixture-art.sh\nscripts/tests/test_fixture_sheet_rows.py'
run_case "fixture comparator with actual native files" "true false true true false" $'scripts/compare-fixture-art.sh\nandroidApp/src/main/AndroidManifest.xml\niosApp/Tripventory/App.swift'
run_case "fixture comparator unknown sibling fails safe" "true true true true false" "scripts/compare-fixture-art-experimental.sh"
run_case "jvm tool scripts"   "true false false false false"  $'scripts/check-changed.sh\nscripts/place-art.sh\nscripts/generate-art-registry.py'
run_case "owner-decision checker plus docs" "false false false false false" $'scripts/owner-decision-doctor.py\ndocs/architecture/OWNER_DECISIONS.md'
run_case "owner-decision checker with production code" "true true false false false" $'scripts/owner-decision-doctor.py\nbackend/src/main/kotlin/Service.kt'
run_case "unknown owner-decision script" "true true true true false" 'scripts/owner-decision-doctor-next.py'
run_case "ci-only Gradle fallback has covering jobs" "true true false false false" $'scripts/check.sh\nscripts/data-doctor.py\nscripts/validate-coordinate-provenance.py'
run_case "web-only scripts"   "true true false false false"   $'scripts/run-web-e2e.sh\nscripts/run-local-demo.sh\nscripts/preview-launch.sh\nscripts/lib/local-postgis.sh'
run_case "check help PR exact scope" "true true false false false" $'scripts/check.sh\nscripts/test-check-help.sh\nscripts/tests/test_check_help.py'
run_case "demo options PR exact scope" "true true false false false" $'scripts/run-local-demo.sh\nscripts/test-run-local-demo-options.sh\nscripts/tests/test_run_local_demo_options.py'
run_case "shell fixtures retain Python discovery" "true false false false false" $'scripts/test-check-help.sh\nscripts/test-run-local-demo-options.sh'
run_case "shell fixture plus Android" "true false true false false" $'scripts/test-check-help.sh\nandroidApp/src/main/AndroidManifest.xml'
run_case "standalone GeoNames import and local fixture stay JVM only" "true false false false false" $'scripts/import-geonames.sh\nscripts/tests/test_import_geonames_cli.py\nREADME.md'
run_case "GeoNames launcher does not suppress changed mobile sources" "true false true false true" $'scripts/import-geonames.sh\ncomposeApp/src/androidMain/kotlin/Platform.kt'
run_case "shell fixture plus iOS" "true false false true false" $'scripts/test-run-local-demo-options.sh\niosApp/Tripventory/App.swift'
run_case "unclassified shell test still fail-safe" "true true true true false" $'scripts/test-new-tool.sh'
run_case "ios test script"    "false false false true false"  $'scripts/run-ios-xcode-tests.sh'
run_case "Mac bootstrap uses required digest only" "false false false false false" "scripts/tripventory-bootstrap.sh"
run_case "manual Wasm comparison workflow only" "false false false false false" .github/workflows/wasm-build-comparison.yml
run_case "claim integration fixture only" "false false false false false" scripts/test-claim-integration.sh
run_case "read-only worksheet generator" "false false false false false" $'scripts/bootstrap-experience-candidates.py\nscripts/tests/test_bootstrap_experience_candidates.py'
run_case "worksheet generator plus published catalogue" "true true false false false" $'scripts/bootstrap-experience-candidates.py\nbackend/src/main/resources/catalogue/sets/world-icons.tsv'
run_case "worksheet generator plus unknown sibling" "true true true true false" $'scripts/bootstrap-experience-candidates.py\nscripts/bootstrap-other.py'
run_case "combined narrow tooling inputs" "false false false false false" $'scripts/data/coordinate-provenance.json\nscripts/bootstrap-experience-candidates.py\nscripts/research-preflight.py'
for helper in scripts/research-source.py scripts/tests/test_research_source.py scripts/preflight-push.sh scripts/tests/test_preflight_push.py; do
  run_case "runner evidence helper: $helper" "false false false false false" "$helper"
done
run_case "research launcher config and probe" "false false false false false" $'.opencode/opencode.jsonc\n.opencode/agents/tripventory-research.md\n.opencode/agents/tripventory-research-probe.md\nscripts/research-preflight.py\nscripts/tests/test_research_preflight.py'
run_case "research probe with real Web/native code" "true true true false true" $'scripts/research-preflight.py\ncomposeApp/src/commonMain/kotlin/App.kt'
run_case "unknown research tooling sibling" "true true true true false" "scripts/research-preflight-extra.py"
run_case "unknown opencode config sibling" "true true true true false" ".opencode/other.jsonc"
run_case "helper/test scripts" "false false false false false" $'scripts/backlog-item.sh\nscripts/check-digest.sh\nscripts/check-pr-body.sh\nscripts/wait-ci.sh\nscripts/ci-failures.sh\nscripts/ci-failures.py\nscripts/tests/test_ci_failures.py\nscripts/next-local.zsh\nscripts/tripventory-bootstrap.sh\nscripts/next-workflow.sh\nscripts/tests/test_next_local.py\nscripts/ci-art-shards.sh\nscripts/warm-devbox.sh'
run_case "Flyway digest checker only" "false false false false false" "scripts/check-flyway-versions.py"
run_case "Flyway digest tests only" "false false false false false" "scripts/tests/test_flyway_versions.py"
run_case "Flyway digest plus backend" "true true false false false" $'scripts/check-flyway-versions.py\nscripts/tests/test_flyway_versions.py\nbackend/src/main/resources/db/migration/V999__test.sql'
run_case "art fixtures/meta"  "true false false false false"  $'catalogue-art/places/production/a.svg\ncatalogue-art/fixtures/manifest.json\ncatalogue-art/manifest.json'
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


# A missing YAML parser is fail-safe in production, but these tests must
# exercise the actual narrowing branch. Install PyYAML before running locally.
if ! python3 -c 'import yaml'; then
  echo "PyYAML is required for workflow scope tests (python3 -m pip install PyYAML==6.0.3)" >&2
  exit 1
fi
# Real workflow step edits: preserve job names and gate metadata while narrowing
# only the affected platform. Use the actual workflow to catch layout drift.
git_run reset -q --hard "$base"
mkdir -p "$tmp/.github/workflows"
cp "$root/.github/workflows/ci.yml" "$tmp/.github/workflows/ci.yml"
git_run add .github/workflows/ci.yml; git_run commit -qm workflow-base
base="$(git_run rev-parse HEAD)"

workflow_edit() { # unique old fragment, replacement
  python3 - "$tmp/.github/workflows/ci.yml" "$1" "$2" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p.read_text()
assert s.count(sys.argv[2]) == 1, sys.argv[2]
p.write_text(s.replace(sys.argv[2], sys.argv[3]))
PY
}
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Run updated web E2E'
git_run commit -qam web-step
check_git "git: web workflow step only" "false true false false false"
workflow_edit 'name: Build framework, Xcode app, and run XCUITest' 'name: Build and verify iOS'
git_run commit -qam ios-step
check_git "git: mixed web and iOS workflow steps" "false true false true false"
git_run reset -q --hard "$base"
workflow_edit 'name: Build Android debug and instrumentation APKs' 'name: Build Android APKs'
git_run commit -qam android-step
check_git "git: Android workflow step only" "false false true false false"
git_run reset -q --hard "$base"
workflow_edit 'name: Run JVM verification' 'name: Run updated JVM verification'
git_run commit -qam jvm-step
check_git "git: JVM workflow step only" "true false false false false"
git_run reset -q --hard "$base"
workflow_edit ':backend:remainingBackendTest' ':backend:updatedRemainingBackendTest'
git_run commit -qam jvm-remaining-step
check_git "git: combined JVM command only" "true false false false false"
git_run reset -q --hard "$base"
# Publication now belongs to the separate trusted screenshot workflow.
# The path table above covers its web/UI routing; the core CI no longer has
# a publisher job. Fixture proof edits intentionally select all platforms.
workflow_edit 'name: Compare reviewed base and tested merge revision' 'name: Compare fixture render evidence'
git_run commit -qam fixture-proof-step
check_git "git: fixture proof workflow step fails safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'needs: [changes, validate-place-art]' 'needs: [changes, validate-place-art, verify-ios]'
git_run commit -qam fixture-proof-dependency
check_git "git: fixture proof dependency fails safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit "needs.changes.outputs.fixture_proof_changed == 'true'" "needs.changes.outputs.fixture_proof_changed == 'false'"
git_run commit -qam fixture-proof-gate
check_git "git: fixture proof gate fails safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'name: Select jobs for this change' 'name: Changed selector'
git_run commit -qam selector
check_git "git: selector job metadata fail-safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'name: Compute job flags' 'name: Compute revised job flags'
git_run commit -qam selector-step
check_git "git: selector job step fail-safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'timeout-minutes: 75' 'timeout-minutes: 70'
git_run commit -qam job-metadata
check_git "git: job metadata fail-safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'JAVA_VERSION: "21"' 'JAVA_VERSION: "25"'
git_run commit -qam global
check_git "git: workflow-wide environment fail-safe" "true true true true false"
git_run reset -q --hard "$base"
printf '\n  new-job:\n    runs-on: ubuntu-24.04\n    steps:\n      - run: echo new\n' >> "$tmp/.github/workflows/ci.yml"
git_run commit -qam unknown-job
check_git "git: unknown job fail-safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: &shared_name Run PostGIS-backed web E2E'
git_run commit -qam anchor
check_git "git: YAML anchor fail-safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'name: Run PostGIS-backed web E2E' $'name: Run PostGIS-backed web E2E\n        name: Duplicate'
git_run commit -qam duplicate-key
check_git "git: duplicate YAML key fail-safe" "true true true true false"
git_run reset -q --hard "$base"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: ['
git_run commit -qam malformed
check_git "git: malformed YAML fail-safe" "true true true true false"
git_run reset -q --hard "$base"
git_run rm -q .github/workflows/ci.yml; git_run commit -qm deleted
check_git "git: workflow deletion fail-safe" "true true true true false"

# A metadata change may already be on main when a later step-only edit
# arrives. Prove that the baseline itself must obey the routing contract.
git_run reset -q --hard "$base"
workflow_edit 'needs: [changes, build-web-e2e]' 'needs: [changes, build-web-e2e, verify-ios]'
git_run commit -qam cross-group-baseline
original_base="$base"
base="$(git_run rev-parse HEAD)"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Verify browser'
git_run commit -qam cross-group-step
check_git "git: existing cross-group dependency fails safe" "true true true true false"
git_run reset -q --hard "$original_base"
workflow_edit "if: needs.changes.outputs.android == 'true'" "if: needs.changes.outputs.jvm == 'true' && needs.changes.outputs.android == 'true'"
git_run commit -qam altered-gate
base="$(git_run rev-parse HEAD)"
workflow_edit 'name: Build Android debug and instrumentation APKs' 'name: Build Android APKs'
git_run commit -qam altered-gate-step
check_git "git: existing unexpected job gate fails safe" "true true true true false"
git_run reset -q --hard "$original_base"
# An already-merged unauthorized claim skip must never become a valid routing baseline.
workflow_edit "github.event.action == 'opened' &&" "github.event.action == 'synchronize' &&"
git_run commit -qam altered-claim-gate
base="$(git_run rev-parse HEAD)"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Verify browser'
git_run commit -qam altered-claim-gate-step
check_git "git: existing unexpected claim gate fails safe" "true true true true false"
git_run reset -q --hard "$original_base"
workflow_edit "needs.changes.outputs.fixture_proof_changed == 'true'" "needs.changes.outputs.fixture_proof_changed == 'false'"
git_run commit -qam altered-proof-gate
base="$(git_run rev-parse HEAD)"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Verify browser'
git_run commit -qam altered-proof-gate-step
check_git "git: existing unexpected fixture proof gate fails safe" "true true true true false"
git_run reset -q --hard "$original_base"
for lane in jvm web; do
  case "$lane" in
    jvm) job=verify-jvm; before='name: Run JVM verification'; after='name: Verify JVM' ;;
    web) job=build-web-e2e; before='name: Run PostGIS-backed web E2E'; after='name: Verify browser' ;;
  esac
  python3 - "$tmp/.github/workflows/ci.yml" "$job" "$lane" <<'PY'
from pathlib import Path
import sys
path, job, lane = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
text = path.read_text()
old = f"needs.changes.outputs.reuse_{lane} != 'true'"
at = text.index(old, text.index(f"  {job}:\n"))
path.write_text(text[:at] + text[at:].replace(old, old.replace("!=", "=="), 1))
PY
  git_run commit -qam "altered-reuse-$lane"
  base="$(git_run rev-parse HEAD)"
  workflow_edit "$before" "$after"
  git_run commit -qam "altered-reuse-step-$lane"
  check_git "git: altered $lane reuse predicate fails safe" "true true true true false"
  git_run reset -q --hard "$original_base"
done
base="$original_base"

check_lint() {
  local name="$1" expected="$2" event="$3" revision="$4" got
  got="$(cd "$tmp" && bash "$root/scripts/ci-workflow-lint-needed.sh" "$event" "$revision")" || { echo "FAIL $name: script error"; fail=1; return; }
  if [ "$got" = "$expected" ]; then echo "ok   $name"; else echo "FAIL $name: expected '$expected' got '$got'"; fail=1; fi
}
check_lint "lint: unchanged push" false push "$base"
echo changed >> "$tmp/docs/a.md"; git_run commit -qam docs
check_lint "lint: docs push" false push "$base"
check_lint "lint: docs PR" false pull_request "$base"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Verify web'
git_run commit -qam workflow
echo changed-again >> "$tmp/docs/a.md"; git_run commit -qam docs-after-workflow
check_lint "lint: multi-commit push includes workflow" true push "$base"
check_lint "lint: PR includes workflow" true pull_request "$base"
old_tip="$(git_run rev-parse HEAD)"
git_run reset -q --hard "$base"
echo force >> "$tmp/docs/a.md"; git_run commit -qam force-push
check_lint "lint: force push removes previous workflow edit" true push "$old_tip"
git_run reset -q --hard "$base"
echo 'self-hosted-runner: {}' > "$tmp/.github/actionlint.yaml"
git_run add .github/actionlint.yaml; git_run commit -qm lint-config
check_lint "lint: configuration edit" true push "$base"
git_run reset -q --hard "$base"
git_run rm -q .github/workflows/ci.yml; git_run commit -qm delete-workflow
check_lint "lint: workflow deletion" true push "$base"
check_lint "lint: missing event base" true push ""
check_lint "lint: initial push" true push 0000000000000000000000000000000000000000
check_lint "lint: unavailable base" true push 1111111111111111111111111111111111111111
check_lint "lint: schedule" true schedule ""
check_lint "lint: manual" true workflow_dispatch ""

# Stub only the recent successful-run and exact marker lookups; use real Git
# history so the cancellation window does not depend on the immediate push base.
gh() {
  case "$*" in
    *actions/workflows/ci.yml/runs*)
      [[ "$*" == *branch=main* && "$*" == *event=push* && "$*" == *status=success* ]] || return 1
      [[ -n "${TEST_MAIN_BASE:-}" ]] && printf '123\t%s\n' "$TEST_MAIN_BASE" ;;
    *actions/runs/123/jobs*) printf '%s\n' "${TEST_MAIN_MARKER:-false}" ;;
    *) return 1 ;;
  esac
}
timeout() {
  [[ "$1 $2 $3" == "-k 2 10" ]] || return 1
  shift 3
  "$@"
}
export -f gh timeout
export GITHUB_REPOSITORY=test-owner/tripventory
export TEST_MAIN_BASE="$base" TEST_MAIN_MARKER=true
git_run reset -q --hard "$base"
check_lint "main lint: same successful revision" false main-push ""
echo one >> "$tmp/docs/a.md"; git_run commit -qam single-docs-push
check_lint "main lint: one docs push" false main-push ""
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Verify Web after cancelled push'
git_run commit -qam workflow-cancelled-push
workflow_tip="$(git_run rev-parse HEAD)"
for push in 2 3 4 5 6; do
  echo "$push" >> "$tmp/docs/a.md"; git_run commit -qam "cancelled-docs-push-$push"
done
echo latest >> "$tmp/docs/a.md"; git_run commit -qam latest-docs-push
check_lint "main lint: workflow from six cancelled predecessors" true main-push ""
TEST_MAIN_BASE="$workflow_tip" check_lint "main lint: validated workflow and docs-only remainder" false main-push ""
TEST_MAIN_MARKER=false check_lint "main lint: incompatible success falls back" true main-push ""
TEST_MAIN_BASE="" check_lint "main lint: unavailable success falls back" true main-push ""
TEST_MAIN_BASE=1111111111111111111111111111111111111111 check_lint "main lint: unavailable Git history falls back" true main-push ""
# Undo the change on main too: its earlier path must remain in the scanned union.
git_run restore --source="$base" -- .github/workflows/ci.yml
git_run commit -qam reverted-workflow
check_lint "main lint: transient workflow edit is still in the push union" true main-push ""
git_run reset -q --hard "$base"
echo fork >> "$tmp/docs/a.md"; git_run commit -qam unrelated-success
fork="$(git_run rev-parse HEAD)"
git_run reset -q --hard "$base"
echo followup >> "$tmp/docs/a.md"; git_run commit -qam unrelated-live-main
TEST_MAIN_BASE="$fork" check_lint "main lint: non-first-parent success falls back" true main-push ""
unset -f gh timeout
unset GITHUB_REPOSITORY TEST_MAIN_BASE TEST_MAIN_MARKER

# PR checks shares one runner across independent path filters.
check_pr_scope() {
  local name=$1 expected=$2 event=${3:-pull_request} before=${4:-HEAD^} got
  got="$(cd "$tmp" && bash "$root/scripts/ci-pr-checks.sh" "$before" HEAD "$event")" || {
    echo "FAIL $name: selector failed"; fail=1; return
  }
  got="$(printf '%s\n' "$got" | sed -n 's/=true$//p' | paste -sd' ' -)"
  if [ "$got" = "$expected" ]; then echo "ok   $name"; else echo "FAIL $name: expected '$expected' got '$got'"; fail=1; fi
}
check_pr_scope "catalogue: unrelated docs" ""
catalogue=backend/src/main/resources/catalogue
mkdir -p "$tmp/$catalogue/sets" "$tmp/scripts"
echo set > "$tmp/$catalogue/sets/example.tsv"
git_run add -A; git_run commit -qm shared-catalogue
check_pr_scope "catalogue: shared set" "achievements research"
check_pr_scope "catalogue: shared set on main" "research" push
git_run mv "$catalogue/sets/example.tsv" scripts/import-anac-airports.py
git_run commit -qm move-out-of-sets
check_pr_scope "catalogue: both sides of rename" "anac achievements research"
echo airport > "$tmp/$catalogue/airport-passengers.tsv"
git_run add -A; git_run commit -qm passengers
check_pr_scope "catalogue: passenger data" "statcan eurostat"
check_pr_scope "catalogue: passenger data on main" "" push
check_pr_scope "catalogue: main with unavailable before" "research release" push missing-base
echo check > "$tmp/scripts/ci-pr-checks.sh"
git_run add -A; git_run commit -qm selector
check_pr_scope "catalogue: selector change" "anac statcan achievements research"
echo site > "$tmp/$catalogue/sets/unesco-sites.tsv"
git_run add -A; git_run commit -qm unesco
check_pr_scope "UNESCO PR includes structural and live checks" "achievements research unesco"
check_pr_scope "UNESCO push keeps live checks PR-only" "research" push
map_dir=composeApp/src/commonMain/composeResources/files/map/styles
mkdir -p "$tmp/$map_dir"
echo style > "$tmp/$map_dir/style.json"
git_run add -A; git_run commit -qm map
check_pr_scope "nested map file" "map"
check_pr_scope "map push" "" push
for path in build.gradle.kts backend/build.gradle.kts scripts/test-release-plan.sh \
  iosApp/Tripventory/en.lproj/InfoPlist.strings .github/workflows/release.yml gradle/wrapper/gradle-wrapper.properties; do
  mkdir -p "$tmp/$(dirname "$path")"
  echo release >> "$tmp/$path"
  git_run add -A; git_run commit -qm release
  check_pr_scope "release PR: $path" "release"
  check_pr_scope "release push: $path" "release" push
done
for action in eurostat-airport-review verify-unesco-live quiet-map-style release-check; do
  mkdir -p "$tmp/.github/actions/$action"
  echo action > "$tmp/.github/actions/$action/action.yml"
done
git_run add -A; git_run commit -qm composite-actions
check_pr_scope "new action definitions" "eurostat unesco map release"
check_pr_scope "action definitions on main" "release" push
if (cd "$tmp" && bash "$root/scripts/ci-pr-checks.sh" missing-base HEAD 2>/dev/null); then
  echo "FAIL catalogue: unknown base accepted"; fail=1
fi

# Real git diff: the classifier itself is normally broad. Only its initial
# exact insertion with the publication-only paths is proved by the comparator.
map_tmp="$(mktemp -d)"
map_git() { git -C "$map_tmp" "$@"; }
map_git init -q
map_git config user.name 'Map selector fixture'
map_git config user.email 'fixture@example.invalid'
mkdir -p "$map_tmp/scripts/map-tiles" "$map_tmp/scripts/tests" "$map_tmp/.github/workflows"
sed '/^# BEGIN map-publication-only routing$/,/^# END map-publication-only routing$/d' "$root/scripts/ci-changes.sh" > "$map_tmp/scripts/ci-changes.sh"
map_git add -A; map_git commit -qm base
map_base="$(map_git rev-parse HEAD)"
cp "$root/scripts/ci-changes.sh" "$map_tmp/scripts/ci-changes.sh"
printf diagnostic > "$map_tmp/scripts/map-tiles/check_oidc_claims.py"
printf fixture > "$map_tmp/scripts/tests/test_map_tiles.py"
printf workflow > "$map_tmp/.github/workflows/map-tiles.yml"
printf notes > "$map_tmp/scripts/map-tiles/README.md"
printf fixture > "$map_tmp/scripts/test-ci-changes.sh"
map_git add -A; map_git commit -qm exact-insertion
map_tip="$(map_git rev-parse HEAD)"
check_map_scope() {
  local name="$1" expected="$2" base="$3" got
  got="$(cd "$map_tmp" && bash scripts/ci-changes.sh "$base" | sed -E 's/^[a-z]+=//' | paste -sd' ' -)"
  if [ "$got" = "$expected" ]; then echo "ok   $name"; else echo "FAIL $name: expected '$expected' got '$got'"; fail=1; fi
}
check_map_scope 'git-mode map-only classifier insertion' 'false false false false false' "$map_base"
printf '\n# unrelated selector edit\n' >> "$map_tmp/scripts/ci-changes.sh"
map_git add -A; map_git commit -qm outside-block
check_map_scope 'git-mode unrelated selector edit remains broad' 'true true true true false' "$map_base"
map_git reset -q --hard "$map_tip"
mkdir -p "$map_tmp/composeApp/src/commonMain/composeResources/files/map"
printf product > "$map_tmp/composeApp/src/commonMain/composeResources/files/map/offline_countries.json"
map_git add -A; map_git commit -qm mixed-product
check_map_scope 'git-mode selector insertion with real product changes remains broad' 'true true true true true' "$map_base"
map_git reset -q --hard "$map_tip"
sed '/^# BEGIN map-publication-only routing$/a\
# unrelated edit inside an already installed block
' "$map_tmp/scripts/ci-changes.sh" > "$map_tmp/changed"
mv "$map_tmp/changed" "$map_tmp/scripts/ci-changes.sh"
printf 'new' >> "$map_tmp/scripts/map-tiles/check_oidc_claims.py"
map_git add -A; map_git commit -qm future-block-edit
check_map_scope 'git-mode edits after initial install remain broad' 'true true true true false' "$map_tip"
rm -rf "$map_tmp"

[ "$fail" -eq 0 ] && echo "all ci-changes cases passed" || { echo "ci-changes tests FAILED" >&2; exit 1; }
