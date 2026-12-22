# Owner-only AeroDataBox flight journey

AeroDataBox stays off in the public app configuration, CI, smoke/screenshots, and any automated PR preview. This is a separate manual path for one owner using a trusted backend, never a setting for generic Codespaces previews.

## Before the first launch

- Wait until the journey-only guard and durable PostgreSQL budget from [#802](https://github.com/mkordas/tripventory/pull/802) are reviewed and released on `main`. Do not use an open PR checkout, a downloaded PR artifact, or a public/shared Codespace.
- On the Mac, or in your **existing owner-private Codespace**, fetch the official `origin/main`, select the exact independently reviewed revision descended from the guarded release, and build the bootJar without secrets. Record the full commit and the SHA-256 of that bootJar, check the tree is clean, and do not substitute another build or branch when it runs. The SHA-256 pins the artifact you built and reviewed; it does not independently attest who built it.
- Install `psql` in the system or standard Homebrew `libpq` directory before launching.
- Use only a dedicated private database already seeded without provider credentials with the current reviewed one-flight fixture. The launcher checks the exact reviewed main revision for that fixture and verifies the configured local owner's three exact manual mutation IDs, routes, dates and durable migrations through one read-only loopback query, then rechecks the approved window before reading the provider key. A missing, expired or changed fixture, legacy demo DB or an extra flight prevents launch. Do not edit the fixture rows or use this database in another process during the session; end the process before the approved flight window closes. Reuse the same persistent dedicated database and preserve its quota ledger (never reset storage to make another paid request). The backend stores its budget in PostgreSQL under a fixed `local` or `preview` scope. To change DB or restore a backup, keep the budget ledger intact; separate DBs do not share a global quota. Operator caps below are per DB/scope and still count against the provider account.
- Do not use repository- or organization-wide Codespaces secrets, `.env` in the workspace, shell history, browser storage, URL parameters, or the GitHub Actions secret store for this launcher. Store the raw key out of git in `~/.config/tripventory/aerodatabox.key` (0600 file in a 0700 directory owned by you). The same rules apply to a separate file containing the local DB password. In Codespaces, use that Codespace's private home directory only. Never transfer either secret to an unreviewed checkout.

## Launch

Build your reviewed worktree with the normal backend bootJar command before adding credentials to the runtime. In a trusted interactive terminal, with the private database already started:

```bash
./gradlew :backend:bootJar
git rev-parse HEAD
install -d -m 700 "$HOME/.local/tripventory-private"
install -m 600 /absolute/path/to/the-reviewed-bootJar.jar "$HOME/.local/tripventory-private/journey.jar"
shasum -a 256 "$HOME/.local/tripventory-private/journey.jar"
python3 scripts/start-private-flight-journey.py local \
  --confirm-owner-private \
  --reviewed-commit <full-reviewed-commit> \
  --jar "$HOME/.local/tripventory-private/journey.jar" \
  --jar-sha256 <full-sha256-recorded-above> \
  --db-name tripventory --db-user tripventory \
  --db-password-file "$HOME/.config/tripventory/journey-db-password" \
  --http-port 5050
```

Use `preview` instead of `local` only inside a dedicated owner-private Codespace that has never hosted an untrusted PR bundle. Never inject the key into the reusable managed PR preview Codespace. The launcher binds to loopback and does not create, label, publish or forward anything. Use your existing authenticated Codespaces SSH connection, for example `gh codespace ssh -c <existing-name> -- -N -L 5050:127.0.0.1:5050`, and open `http://127.0.0.1:5050` on your computer. Do not publish port 5050 or enable public forwarding; if a port is already public, stop and remove that exposure before enabling the provider. The launcher runs only the backend; use the existing private frontend configuration if your reviewed bootJar does not bundle Web assets.

The backend gets the key through its process environment, not Java command-line arguments and not the browser build. It contacts only the official RapidAPI AeroDataBox host, only for journey lookup, with automatic refresh disabled. Caps: **1 raw call per rolling 24 h, 50 per rolling 31 days**, at least 1 s between requests, one in flight, zero local wait and no board reserve. A shared key across two databases is still one provider account: observe the provider account quota separately. Board and flight search remain on their normal nonpaid paths. Stop the process to turn the provider off; no persisted opt-in flag is created.

## Future dynamic private previews

Do not change the generic `pr-preview.yml` or its `env -i` runtime. It accepts PR binaries and reuses a workspace; port privacy is not process isolation. A separate owner-only workflow can use `preview-main-admission.sh` before any secret enabled job: owner actor and triggering actor, dispatch from protected main, live branch commit/tree equality and freshly built matching backend/Web bundle. Pin both to the same admitted main commit; no branch/SHA argument, PR artifact, or shared cache is accepted. Provision the live code only in a fresh dedicated private Codespace that the generic PR pipeline cannot discover or reuse, with owner-authenticated forwarding. Use the existing main-only `tripventory-preview` GitHub Actions environment for the encrypted key; reference it only in the admitted deploy job, never in the generic workflow or Codespaces environment. Release it only into the admitted backend runtime, and wipe that machine at expiry.

A new Codespace database must never create a new paid allowance. Before provisioning (and again before granting provider credentials if admission changed), atomically reserve the **whole lifetime allowance** in an owner-controlled control-plane ledger that survives Codespace deletion. A first version can conservatively charge two raw calls per fresh live session against the configured account's rolling 24-hour and 31-day limits, record request identity for idempotent retries, and never refund ambiguous or unused reservations. Ensure the per-session DB cap cannot refill during a session: hard expiry well inside 24 hours, one Java process and no database resets/restarts under the same reservation, otherwise require a separate reservation before the first new process. Fail closed if branch identity, private port, ledger or cleanup cannot be verified. Serialize launches for one account; manual launches on the same provider account must not run independently of that budget. CI, screenshot runs, all normal PR previews and readiness checks remain secretless.

No dynamic credentialed route is implemented here. Until protected-main admission, the durable control-plane reservation, and owner-private lifecycle all pass synthetic tests, dynamic previews remain on synthetic/estimated data.
