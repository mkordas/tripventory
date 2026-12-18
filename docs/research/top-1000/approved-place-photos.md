# Photo fallback for Tripventory

Individual artwork always wins. The place detail can display a reviewed
photograph only after its individual artwork lookup resolves as missing.
Do not place photos on map pins, in art collectibles or automatic exports.
The existing category emblems/labels remain the fallback when the image is
absent, corrupt, or not approved.

The initial offline fallback is deliberately small (no new network dependency):
Wikimedia Commons discovery provides candidates, never publication rights.
After checking exact subject, source, author, license, third-party rights,
and any cropping or resizing, the reviewer records a canonical UUID and
credit in `composeApp/src/commonMain/composeResources/files/place-photos/approved.tsv`.
The referenced normalized JPEG is named by its SHA-256, with maximum 768px per
side and 160 KiB per image. The total bundle is capped at 64 assets and 8 MiB.
Use only the explicit license URL allowlist, source file page, plain creator
name, change notice, and independently reviewed reference. Keep original
file and upstream evidence outside the application bundle. No runtime third-
party requests; source/licence links open only on explicit tap.

Data Doctor rejects missing files, unregistered assets, mismatched hashes,
invalid or duplicate canonical IDs, missing attribution and oversized images.
A blank ledger is intentional until actual rights are verified. No stock or
sample image is passed off as the actual landmark. Expand beyond the budget
only with a first-party storage/offline cache integration, not by bloating app
downloads.
