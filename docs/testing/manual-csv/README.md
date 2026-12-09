# Manual test data: flight CSV import + Flight data check (TV-040)

Paste a file into Places -> Import -> CSV content -> Preview.

## 1-mixed-quality.csv (use on a clean account)
| Row | Expected preview state | Notes |
| --- | --- | --- |
| 2-4 | Ready | clean flights |
| 5 | Duplicate | exact copy of row 2 (DUPLICATE_IN_FILE) |
| 6 | Invalid | overlaps row 2 (TIMELINE_OVERLAP); cannot be kept |
| 7 | Invalid | unknown airport ZZZ -> "Remove from import" |
| 8 | Invalid | impossible local time |
| 9 | Invalid | arrival before departure |
| 10 | Invalid | KRK->JFK in 60 min (IMPLAUSIBLE_DURATION); cannot be kept |
| 11 | Ready | UTC zone: after commit, flagged AMBIGUOUS_ZONE with an "align to airport zone" proposal |
| 12 | Ready | future flight: after commit, UNCONFIRMED -> "confirm as planned" |

Checks: remove invalid rows 6-10 (button visible, row moves to Done, cannot be kept, survives "reset review"); commit (must never fail on a kept row); open the Flight data check banner; "Confirm all" should only list confirm-as-completed/planned items (not zone alignment); "Remove flight" works.

## Re-import behaviour
1. Paste file 1 again before committing -> message says the earlier review is being continued.
2. After committing, paste file 1 again -> new preview, rows 2-4, 10-12 are Duplicate (already imported); if all rows are duplicates the page says nothing new.
3. Delete a flight, paste again -> that row is importable again.

## 2-same-day-different-time.csv (after committing file 1)
Row 2: same flight/route/date as LO381 but different time -> Needs review (AMBIGUOUS_EXISTING_FLIGHT; it would be Invalid instead if its time overlapped LO381). Row 3: new, Ready.
