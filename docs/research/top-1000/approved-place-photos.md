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
An empty ledger is valid until actual rights are verified. No stock or
sample image is passed off as the actual landmark. Expand beyond the budget
only with a first-party storage/offline cache integration, not by bloating app
downloads.


## First source-reviewed fallback: Iguazú Falls

The 330 × 175 Commons thumbnail of **Iguazu Falls Panorama 2009.jpg** is
credited to Mariordo (Mario Roberto Durán Ortiz), under
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
[File and license evidence](https://commons.wikimedia.org/w/index.php?title=File:Iguazu_Falls_Panorama_2009.jpg&oldid=1304734964).
The image shows the broad transboundary cascade system from the Brazilian side;
it is not a photograph of a different site or a claim that the viewpoint is
the whole attraction. We reuse the upstream resize without further edits. The
curated stable seed is `TRIPVENTORY_SIGHT:iguazu-falls`; neither of the separate
UNESCO park entities inherits this photo. Approved individual artwork wins
as soon as it exists on a detail screen.
