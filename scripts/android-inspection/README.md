# Android artifact inspection

Run **Actions → Android artifact inspection → Run workflow** on reviewed `main`.
Download `android-inspection-workflow_dispatch-<sha>` within 14 days. Check the
repository, workflow, event, branch, revision, run ID and attempt against GitHub.
PR runs exercise the tooling on the synthetic merge commit and are previews only.
A green job means the evidence was collected. Adoption still requires independent
rights and privacy review. Release and device gates remain separate.

The workflow uses the repository wrapper and Android release configuration.
It requires no application secrets, user files, signing key or URL input.
Only this workflow loads the Gradle init script. It inspects the actual Activity
and Activity Compose selections and resolves ZXing Core in a separate configuration.
It fails if Core enters the app graph. No candidate code is executed.

- `release.tsv` and `candidate.tsv` list requesting component, requested selector
  and selected component. Review transitive changes and version conflicts.
- `report.json` records SHA-256, byte sizes, embedded notice texts and hashes,
  nested JARs, class counts, selected manifest declarations and static references.
  Compare each archive with the [boarding-pass dossier](../../docs/implementation/status/TV-707.md)
  and the pinned values in `report.py`. Central's SHA-1 is a consistency check only.
  Reconcile absent or incomplete notices with upstream licences and NOTICE files.
- Review `ActivityResultRegistry`, `PickVisualMedia`, ZXing `Result` and
  `MultiFormatReader` references, especially logging, saved state and URI handling.
  Other classes show selected I/O, network, reflection and diagnostics references.
  References do not prove execution, data content, absence of other sinks or
  device behavior. The manifest summary covers the existing app and individual
  AARs. It cannot certify a future scanner integration or the final signed APK.

Record the trusted run URL, SHA, hashes, exceptions and independent findings in
the consuming ticket. For new coordinates or version changes, review the pinned
scope, publisher digests, expected bytecode references and tests in a PR first.
Never attach the raw Gradle staging directory to a report.
