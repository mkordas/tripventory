-- Keep anonymous billing continuity across a timetable edit or deletion of the last watch.
-- No user, tail, gate, provider response or location is copied into the ledger.
ALTER TABLE pulse_attempt ADD COLUMN schedule_group BIGINT,
    ADD COLUMN planned_out TIMESTAMPTZ, ADD COLUMN planned_in TIMESTAMPTZ;
UPDATE pulse_attempt a SET schedule_group=hashtextextended(split_part(o.leg_key,'|',1)||'|'||
    split_part(o.leg_key,'|',2)||'|'||split_part(o.leg_key,'|',3),1),
    planned_out=o.departure_at, planned_in=o.arrival_at
FROM pulse_occurrence o WHERE a.occurrence_id=o.occurrence_id;
CREATE INDEX pulse_debit_schedule ON pulse_attempt(scope,schedule_group,planned_out) WHERE schedule_group IS NOT NULL;
