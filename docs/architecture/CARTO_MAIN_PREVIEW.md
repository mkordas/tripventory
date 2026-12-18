# CARTO preview from protected main

**Current capability:** secretless admission preflight only. In GitHub Actions,
select **CARTO main preview preflight**, then **Run workflow** from `main`.
The repository owner must both start and trigger the run. The job admits the
checkout only if GitHub reports that `main` is protected and if the checkout
commit and tree match the current main tip. An unprotected main explicitly fails before checkout; do not activate a workflow by weakening that check. If main advanced after dispatch, retry. No environment secrets are read and no preview runtime is started.

The existing **On-demand PR preview** is a separate path. It must remain ATLAS
and must neither reference the dedicated CARTO environment nor run with its
credential. Production is unchanged.

## Before the first live run

1. Complete TV-888 (provider, privacy, and zero-cost qualification) and TV-802
   (tiles, attribution, and ATLAS fallback). The web client must omit credentials
   on tile requests and send only its origin as referrer, not a path or query.
2. Keep `main` protected and create a dedicated GitHub deployment environment
   restricted to protected `main` with owner approval. Do not reuse the existing
   PR preview environment, runtime, workspace, cache, artifact, or forwarded
   port. Build from the admitted checkout in a clean trusted runtime. Recheck
   the source identity before runtime configuration; an artifact manifest alone
   is not trusted proof.
3. Establish a stable, private HTTPS hostname for that runtime, distinct from
   PR previews and production. Obtain a dedicated Basemaps-only browser key
   restricted to that **exact** hostname in the
   [CARTO dashboard](https://dashboard.basemaps.carto.com/?embed=1). Never
   allow a wildcard on a shared hosting domain. Do not reuse a key already
   staged for generic PR previews. A browser tile key is visible to preview
   users in their browser network inspector by design.
4. Future trusted deployment must default to off and deliver configuration
   only at runtime, never in source, build output, logs, or artifacts. Verify
   tiles and attribution from the allowed host, ATLAS from an unauthorized host
   or with the key absent, and no CARTO requests from PR previews or production.
