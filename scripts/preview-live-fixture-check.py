#!/usr/bin/env python3
"""Verify trusted preview-only fixture scope and timing before reserve; never fetches a flight."""
from datetime import date, datetime, timedelta, timezone
import json
from pathlib import Path
import re
import sys
from uuid import UUID


def moment(value):
    parsed = datetime.fromisoformat(value[:-1] + '+00:00' if value.endswith('Z') else value)
    if parsed.utcoffset() is None:
        raise ValueError("Fixture schedule must include explicit offsets.")
    return parsed


def check(data, now):
    if type(data["schema"]) is not int or data["schema"] != 1:
        raise ValueError("Unexpected private preview fixture schema.")
    real = data["manualFlight"]
    flight = real["flight"]
    departure = moment(data["scheduledDepartureUtc"])
    arrival = moment(data["scheduledArrivalUtc"])
    trip_times = [
        moment(flight[field]["localDateTime"] + flight[field]["utcOffset"])
        for field in ("departure", "arrival")
    ]
    if (flight["status"] != "PLANNED" or flight["timePrecision"] != "EXACT_INSTANT"
            or not re.fullmatch(r"[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?", flight["flightNumber"])
            or not re.fullmatch(r"[A-Z]{3}", flight["originIata"])
            or not re.fullmatch(r"[A-Z]{3}", flight["destinationIata"])
            or flight["originIata"] == flight["destinationIata"]
            or not departure < arrival or trip_times != [departure, arrival]):
        raise ValueError("Fixture must have exactly the approved scheduled real flight.")
    earliest = moment(data["earliestPaidOpenUtc"])
    latest = moment(data["latestPaidOpenUtc"])
    if earliest != departure - timedelta(hours=3) or latest != arrival + timedelta(minutes=90):
        raise ValueError("Unexpected private preview paid-open window.")
    if not earliest <= now <= latest:
        raise ValueError("Approved static flight is not currently eligible. Rotate the reviewed fixture before reserving.")
    expected = data["expectedPaidRequest"]
    number, day = flight["flightNumber"], flight["departure"]["localDateTime"][:10]
    if expected != {"method": "GET", "path": f"/flights/number/{number}/{day}",
                    "query": {"dateLocalRole": "Departure", "withAircraftImage": "false",
                              "withLocation": "true", "withFlightPlan": "false"}}:
        raise ValueError("Unexpected provider request shape in the static fixture.")
    seen = {UUID(real["clientMutationId"])}
    synthetic = data["syntheticFlights"]
    if not isinstance(synthetic, list) or not synthetic:
        raise ValueError("Synthetic negative-control fixtures are required.")
    for body in synthetic:
        mock = body["flight"]
        key = UUID(body["clientMutationId"])
        if (key in seen or mock["flightNumber"] is not None
                or mock["status"] != "COMPLETED" or mock["timePrecision"] != "DATE_ONLY"):
            raise ValueError("A synthetic control could look eligible or reuse a mutation ID.")
        for field in ("departure", "arrival"):
            if mock[field].get("utcOffset") is not None:
                raise ValueError("A synthetic date-only flight must not have a UTC offset.")
            date.fromisoformat(mock[field]["localDateTime"])
        seen.add(key)


if __name__ == "__main__":
    try:
        check(json.loads(Path(sys.argv[1]).read_text()), datetime.now(timezone.utc))
    except (OSError, ValueError, TypeError, KeyError, IndexError) as exc:
        sys.exit(str(exc) if type(exc) is ValueError else "Could not verify the trusted static preview fixture.")
