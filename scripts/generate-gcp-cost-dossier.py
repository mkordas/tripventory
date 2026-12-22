#!/usr/bin/env python3
"""Generate the deterministic TV-714 GCP monthly-cost dossier."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
INPUT_PATH = ROOT / "deploy" / "gcp" / "cost-inputs.json"
OUTPUT_PATH = ROOT / "deploy" / "gcp" / "COST_DOSSIER.md"


def euro(value: float) -> str:
    return f"{value:.2f}"


def load_inputs() -> dict:
    with INPUT_PATH.open(encoding="utf-8") as handle:
        return json.load(handle)


def render(data: dict) -> str:
    metadata = data["metadata"]
    prices = data["prices_eur"]
    free_tier = data["free_tier"]
    fixed = data["fixed_inputs"]
    uncertainty_multiplier = metadata["uncertainty_multiplier"]

    scenario_totals = []
    scenario_tables = []

    for scenario in data["scenarios"]:
        requests = scenario["active_users"] * scenario["requests_per_active_user"]
        request_seconds = requests * scenario["average_request_seconds"]
        vcpu_seconds = request_seconds * scenario["vcpu_per_request"]
        memory_gb_seconds = request_seconds * scenario["memory_gb_per_request"]

        rows = [
            (
                "Cloud SQL instance",
                "fixed",
                f"1 × {scenario['database_tier']}, {scenario['database_availability_type']}, 730 hours",
                fixed["cloud_sql_hours_month"]
                * scenario["cloud_sql_instance_hour_price_eur"]
                * scenario["cloud_sql_availability_price_multiplier"],
                fixed["cloud_sql_hours_month"]
                * scenario["cloud_sql_instance_hour_price_eur"]
                * scenario["cloud_sql_availability_price_multiplier"],
            ),
            (
                "Cloud SQL storage",
                "variable",
                f"{scenario['database_storage_gb']:.0f} GB",
                scenario["database_storage_gb"] * prices["cloud_sql_storage_gb_month"],
                scenario["database_storage_gb"] * prices["cloud_sql_storage_gb_month"],
            ),
            (
                "Cloud SQL backups/PITR",
                "variable",
                f"{scenario['database_backup_storage_gb']:.0f} GB, 7 daily backups",
                scenario["database_backup_storage_gb"] * prices["cloud_sql_backup_storage_gb_month"],
                scenario["database_backup_storage_gb"] * prices["cloud_sql_backup_storage_gb_month"],
            ),
            (
                "Cloud Run requests",
                "variable",
                f"{requests:,} requests",
                requests / 1_000_000 * prices["cloud_run_requests_million"],
                max(0, requests - free_tier["cloud_run_requests_month"]) / 1_000_000
                * prices["cloud_run_requests_million"],
            ),
            (
                "Cloud Run vCPU",
                "variable",
                f"{vcpu_seconds:,.0f} vCPU-seconds",
                vcpu_seconds * prices["cloud_run_vcpu_second"],
                max(0, vcpu_seconds - free_tier["cloud_run_vcpu_seconds_month"])
                * prices["cloud_run_vcpu_second"],
            ),
            (
                "Cloud Run memory",
                "variable",
                f"{memory_gb_seconds:,.0f} GB-seconds",
                memory_gb_seconds * prices["cloud_run_memory_gb_second"],
                max(0, memory_gb_seconds - free_tier["cloud_run_memory_gb_seconds_month"])
                * prices["cloud_run_memory_gb_second"],
            ),
            (
                "Network egress",
                "variable",
                f"{scenario['network_egress_gb']:.0f} GB",
                scenario["network_egress_gb"] * prices["cloud_run_network_egress_gb"],
                max(0, scenario["network_egress_gb"] - free_tier["cloud_run_network_egress_gb_month"])
                * prices["cloud_run_network_egress_gb"],
            ),
            (
                "Cloud Logging",
                "variable",
                f"{scenario['logging_gb']:.0f} GB",
                scenario["logging_gb"] * prices["cloud_logging_gb"],
                max(0, scenario["logging_gb"] - free_tier["cloud_logging_gb_month"])
                * prices["cloud_logging_gb"],
            ),
            (
                "Secret Manager",
                "fixed",
                f"{fixed['secret_manager_versions']} active version",
                fixed["secret_manager_versions"] * prices["secret_manager_version_month"],
                max(0, fixed["secret_manager_versions"] - free_tier["secret_manager_versions_month"])
                * prices["secret_manager_version_month"],
            ),
            (
                "Artifact Registry storage",
                "fixed",
                f"{fixed['artifact_registry_storage_gb']:.2f} GB",
                fixed["artifact_registry_storage_gb"] * prices["artifact_registry_storage_gb_month"],
                max(0, fixed["artifact_registry_storage_gb"] - free_tier["artifact_registry_storage_gb_month"])
                * prices["artifact_registry_storage_gb_month"],
            ),
            ("App/web signing", "fixed", data["signing_and_providers"]["signing"], fixed["app_web_signing_month"], fixed["app_web_signing_month"]),
            ("External providers", "fixed", data["signing_and_providers"]["providers"], fixed["external_providers_month"], fixed["external_providers_month"]),
        ]

        gross_total = sum(row[3] for row in rows)
        billable_total = sum(row[4] for row in rows)
        uncertainty = billable_total * (uncertainty_multiplier - 1)
        scenario_totals.append((scenario["name"], gross_total, billable_total, billable_total + uncertainty))

        table = [
            f"### {scenario['name']}",
            "",
            f"- Environment: {scenario['environment']}",
            f"- MAU: {scenario['mau']:,}",
            f"- Modeled monthly total: **EUR {euro(billable_total)}**",
            f"- Gross before free tier: EUR {euro(gross_total)}",
            f"- 25% uncertainty reserve: EUR {euro(uncertainty)}",
            f"- Planning ceiling with uncertainty: EUR {euro(billable_total + uncertainty)}",
            "",
            "| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |",
            "|---|---|---|---:|---:|---:|",
        ]
        for name, kind, assumptions, gross, billable in rows:
            reduction = max(0.0, gross - billable)
            table.append(
                f"| {name} | {kind} | {assumptions} | {euro(gross)} | {euro(reduction)} | {euro(billable)} |"
            )
        scenario_tables.append("\n".join(table))

    lines = [
        "# TV-714 GCP monthly cost dossier",
        "",
        f"- Date: {metadata['as_of']}",
        f"- Currency: {metadata['currency']}",
        f"- Region: {metadata['region']}",
        f"- Price basis: {metadata['price_basis']}.",
        f"- Exchange basis: {metadata['exchange_basis']}.",
        "- Provisioning: none. TV-275 owns project creation, credential activation, signing, provisioning and cutover.",
            f"- Motion worker: {data['signing_and_providers']['motion_worker']}.",
        "",
        "## Reproduction",
        "",
        "Run `python3 scripts/generate-gcp-cost-dossier.py --check`. Inputs are committed in `deploy/gcp/cost-inputs.json`; no cloud API is queried.",
        "",
        "## Scenario totals",
        "",
        "| Scenario | Gross EUR | Billable EUR | Planning ceiling EUR |",
        "|---|---:|---:|---:|",
    ]
    for name, gross, billable, ceiling in scenario_totals:
        lines.append(f"| {name} | {euro(gross)} | {euro(billable)} | {euro(ceiling)} |")

    lines.extend(["", "## Detailed scenarios", ""])
    lines.extend(scenario_tables)
    lines.extend(
        [
            "",
            "## Free-tier limits and assumptions",
            "",
            f"- Cloud Run: {free_tier['cloud_run_requests_month']:,} requests, {free_tier['cloud_run_vcpu_seconds_month']:,} vCPU-seconds, and {free_tier['cloud_run_memory_gb_seconds_month']:,} GB-seconds per month.",
            f"- Cloud Logging: {free_tier['cloud_logging_gb_month']} GB per month.",
            f"- Artifact Registry: {free_tier['artifact_registry_storage_gb_month']} GB storage per month.",
            f"- Secret Manager: first {free_tier['secret_manager_versions_month']} versions are not billed in this model.",
            "- Cloud SQL instance, storage, and backups have no applicable free tier in this dossier.",
            "- Cloud Run scale-to-zero is mandatory; the database remains always-on and therefore produces fixed cost.",
            "- Backups use Google-managed encryption and a seven-day on-demand/PITR plan. CMEK is not modeled.",
            "- Direct VPC egress is limited to private ranges; internet egress remains in the modeled network line.",
            "",
            "## Uncertainty",
            "",
            "- The planning ceiling adds 25% for usage variance, storage growth, request-duration variance, and price-list drift.",
            "- Prices are reviewable model inputs, not a live Google quotation or contractual offer.",
            "- TV-275 must refresh prices and rerun this dossier against the actual project, signing, production provider plans, and observed traffic before any approval or cutover.",
            "- The current owner-approved budget remains **EUR 0**, so every positive scenario remains non-launchable without a new budget decision.",
            "",
        ]
    )
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="fail if the committed dossier is stale")
    arguments = parser.parse_args()
    data = load_inputs()
    rendered = render(data)
    if arguments.check:
        current = OUTPUT_PATH.read_text(encoding="utf-8") if OUTPUT_PATH.exists() else ""
        if current != rendered:
            print("deploy/gcp/COST_DOSSIER.md is stale; run scripts/generate-gcp-cost-dossier.py", file=sys.stderr)
            return 1
        print("PASS: GCP cost dossier is reproducible")
        return 0
    OUTPUT_PATH.write_text(rendered, encoding="utf-8")
    print(f"Wrote {OUTPUT_PATH}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
