# Booking attachment extraction (TV-722)

Qualification dossier and binding contract for reading PDF and calendar (ICS) attachments in supported Gmail booking emails. It extends [Gmail sync security](GMAIL_SYNC_SECURITY.md) under OD-29 and OD-50. It is engineering research, not legal advice, and approves no live access. TV-723 owns that decision.

## Current state

- The initial release cannot read attachments. A plain `MailboxPort` has no call to list or open one.
- The extraction path runs only with fake providers and invented bookings. There is no Spring bean, API, live adapter or stored user data.
- Calendar files use a first-party strict reader. PDF text extraction has **no production implementation**. Without an approved reader a PDF is not requested at all and counts as unread.

## Access

Opening an attachment needs all of the following. Any missing item keeps every file closed.

1. A worker built with `BookingDocuments`.
2. A provider adapter that implements the optional `AttachmentPort`.
3. The owner's separate opt-in for the current consent version. It is stored in the encrypted connection state and checked in the same transaction as every request permit.
4. A message that passed the existing sender, label and receipt-window checks and whose sender authentication is aligned. Unknown authentication is enough for text review, not for opening a file.

The opt-in applies to messages checked from then on. It does not widen the scan or reopen mail that was already checked. Turning it off fences work in flight, erases attachment suggestions and their booking digests, and leaves ordinary sync running. The email itself stays marked as checked until the normal expiry, so a later opt-in does not reopen it and dismissed flights cannot return. An ordinary suggestion that pointed at an erased one stays, as a possible match. Disconnect and account deletion erase everything, as before.

No new Google scope is involved: `gmail.readonly` already covers [attachment content](https://developers.google.com/workspace/gmail/api/reference/rest/v1/users.messages.attachments/get). The disclosure must still say that Tripventory would start opening files.

## Limits

| Item | Limit |
| --- | --- |
| Types | `application/pdf` with `.pdf`, `text/calendar` with `.ics`. Type, file name and content must agree. |
| Per message | 50 listed parts, 4 supported files, 4 MiB declared in total, 8 flight legs |
| Per file | PDF 2 MiB, ICS 64 KiB, enforced again while reading |
| Per run | 10 attachment downloads inside the existing request, quota and 120-second limits |
| PDF | 8 MiB expanded across all streams, 200 streams, 20 pages counted by name (`/Page`, `/Contents`, `/MediaBox`) |
| ICS | 400 lines, 1000 characters per unfolded line |
| Time | 5 seconds per file, 2 readers at once. A file that finds no free reader counts as unread. No file starts with less than 20 seconds of the run left. The email waits for the next run. If this run got nothing else done, waiting would not help, so the email finishes with those files unread. |

Archives, embedded or forwarded messages, images and every other type are never requested. Exceeding a limit rejects the file, never a truncated part of it.

## Parsing

- **PDF gate.** First-party code checks the raw bytes before a PDF library sees the file. The whole file must follow a small strict grammar, so every stream is found, expanded and inspected. Every stream must be compressed. Object, stream, cross-reference and trailer keywords may not appear anywhere else, even in strings, comments or stored data, and no refused name may appear in any byte, because a lenient reader can be steered into strings, comments or stream data. Malformed name escapes and escaped control characters are refused, since readers disagree about them. It also refuses encryption, scripts, links, forms, launch actions, embedded files, external streams, object streams, JPEG and other image filters, filter chains and predictors. It can refuse a harmless file, sometimes only because a keyword occurs by chance in compressed data. The user then imports the booking by hand.
- **What the gate does not bound.** The page count is a hint, because a reader may treat other objects as pages. A small PDF can refer to the same page or content stream many times. The gate counts bytes once, so a reader that follows every reference can still do far more work. Only the reader's own process limits can stop that.
- **Calendar.** Unknown properties fail the whole file. Attachments, alarms and links count as active content. Calendar dates and status must agree with the booking text. An all-day `DTEND` is exclusive (RFC 5545). The manual ICS import keeps its own lenient reader, because the user picks that file and reviews each row.
- **Booking text.** Attachments use the same exact template as inline mail. Free text, names and passenger lines are unsupported.
- **Results.** Every leg becomes its own Tier C review item with its own passenger confirmation. Identical copies in one email collapse. Contradictory or unlabelled legs stay separate and are marked as possible matches. An item says when another file in the same email could not be read.
- **Privacy.** Bytes, file names and parser errors stay in memory for one call. Storage holds the encrypted suggestion, keyed digests and a generic outcome. Nothing goes to a network, a log or external AI.

## Library options

Checked 2026-12-27 against Maven Central metadata.

| Option | License | Assessment |
| --- | --- | --- |
| [Apache PDFBox 3.0.8](https://repo1.maven.org/maven2/org/apache/pdfbox/pdfbox/3.0.8/) | Apache-2.0 | **Preferred candidate.** Zero cost. Brings `pdfbox-io`, `fontbox`, `commons-logging` and Bouncy Castle, each needing notices. The [advisory list](https://pdfbox.apache.org/security.html) names two 3.0 path traversal issues in an example tool, the later one fixed in 3.0.8. The project treats excessive CPU, memory and recursion as outside its security scope, so isolation is our job. |
| [OpenPDF 4.0.1](https://repo1.maven.org/maven2/com/github/librepdf/openpdf-parent/4.0.1/) | LGPL-2.1 or MPL-2.0 | Fallback. Text extraction is secondary to PDF creation. |
| [iText 9.8.2](https://repo1.maven.org/maven2/com/itextpdf/root/9.8.2/) | AGPL-3.0 or commercial | Rejected. Unacceptable copyleft terms or a purchase. |
| ical4j 4.5.2, biweekly 0.6.8 | ical4j's own license file, FreeBSD | Not needed. A general calendar parser accepts far more than the few properties used here. |

The advisory list was read through a search result because this environment blocks `pdfbox.apache.org`. The per-artifact license files, notices and checksums were not reviewed. Both belong to adoption.

**Decision:** adopt no dependency now. The ticket requires a fake reader until approval, and OD-50 leaves PDF and ICS attachments with TV-723.

## Required before live use (TV-723)

1. Owner approval of the expanded access, the disclosure text and the retention rules above, including any Google reassessment.
2. Library approval at an exact version: license files and notices for all transitive artifacts, checksums and current advisories.
3. A PDF reader in a **separate process** without network, file system access or inherited secrets, with CPU and memory limits and a forced stop. Prove it with files that repeat page and content references, which the gate accepts. Also repeat the gate bypass tests against the chosen library, because they were run only against Poppler. The in-process time limit abandons a stuck thread but cannot stop it, which is acceptable only for the fake.
4. Real issuer templates with rights-cleared samples. Many airline PDFs contain links, JPEG logos, object streams, uncompressed metadata or predictor-coded streams, which version 1 refuses. Accepting either needs its own review.
5. Load, erasure, backup and rollback evidence with attachments on, and a kill switch independent of ordinary sync.

## Verification

`MailboxDocumentsTest` covers malformed, oversized, encrypted and active files, disguised content, decompression abuse, hangs and leg ambiguity. `MailboxAttachmentIntegrationTest` covers opt-in, storage, withdrawal, erasure, replay, linked ordinary notices and budgets against PostGIS. The settings preview shows the same rules with sample data and no provider access.
