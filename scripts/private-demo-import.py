#!/usr/bin/env python3
"""Load only display facts into a private demo behind restricted ingress."""
import argparse
import collections
import calendar
from datetime import date
import getpass
import http.cookiejar
import importlib.util
import json
import sys
import uuid
from pathlib import Path
from urllib import error, parse, request


def load_byair():
    path = Path(__file__).parent / "codespaces-owner" / "tripventory.py"
    spec = importlib.util.spec_from_file_location("tripventory_byair", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class DemoApi:
    base = "/api/v1/auth/sessions/demo"

    def __init__(self, origin, identity_token=None, mappings=None):
        host = parse.urlsplit(origin)
        if host.scheme != "https" or not host.hostname or host.username or host.password or host.path or host.query or host.fragment:
            raise ValueError("A canonical HTTPS origin is required")
        self.origin = origin
        self.identity_token = identity_token
        self.mappings = mappings or {}
        self.http = request.build_opener(NoRedirect(), request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(self, method, path, body=None, exchange=False):
        headers = {"Accept": "application/json", "Origin": self.origin}
        if self.identity_token:
            headers["X-Serverless-Authorization"] = "Bearer " + self.identity_token
        if exchange:
            headers.update({"X-Tripventory-Session": "1", "Content-Type": "text/plain"})
            data = body.encode() if body is not None else None
        else:
            headers.update({"Authorization": "Bearer tripventory-demo-browser", "Content-Type": "application/json"})
            data = json.dumps(body).encode() if body is not None else None
        req = request.Request(self.origin + path, method=method, data=data, headers=headers)
        with self.http.open(req, timeout=90) as response:
            payload = response.read()
            return response.status, json.loads(payload) if payload else None

    def place(self, place):
        if not place:
            return None
        key = "|".join(str(place.get(k, "")) for k in ("type", "countryCode", "name", "catalogueId"))
        if key in self.mappings:
            mapped = str(uuid.UUID(self.mappings[key]))
            _, entity = self.call("GET", "/api/v1/entities/" + mapped)
            if entity["entityType"] != place.get("type"):
                raise ValueError("mapped entity type differs")
            return mapped
        if place.get("iata"):
            code = place["iata"]
            _, airports = self.call("GET", "/api/v1/airports?" + parse.urlencode({"query": code}))
            ids = [row["geoEntityId"] for row in airports if row["iataCode"] == code]
            if len(ids) == 1:
                return ids[0]
        if place.get("name") and place.get("type") in ("CITY", "ATTRACTION"):
            _, result = self.call("POST", "/api/v1/stories/import-place",
                                  {k: place[k] for k in ("name", "countryCode", "type")})
            return result.get("geoEntityId")
        return None


def stable_key(kind, key):
    return str(uuid.uuid5(uuid.NAMESPACE_URL, "tripventory/private-demo/" + kind + "/" + key))


def story_time(raw):
    # Only structured timing facts cross the private-demo boundary; prose stays excluded.
    result = {k: raw[k] for k in ("precision", "semantics", "startsOn", "endsOn", "approximate",
                                   "season", "hemisphere", "decade", "ageYears", "openEndDirection",
                                   "needsBirthYear", "inheritedFromJourney") if k in raw}
    if raw.get("value"):
        day = raw["value"]
        if (result.get("precision") not in (None, "EXACT_DAY")
                or result.get("semantics") not in (None, "POINT")
                or result.get("startsOn") not in (None, day) or result.get("endsOn") not in (None, day)):
            raise ValueError("conflicting exact-day facts")
        result.update(precision="EXACT_DAY", startsOn=day, endsOn=day, semantics="POINT")
    if result.get("precision") == "EXACT_DAY" and result.get("startsOn") and result.get("endsOn") is None:
        result["endsOn"] = result["startsOn"]

    # Match the canonical server's range rules before an operator starts any writes.
    precision = result.get("precision", "UNKNOWN")
    semantics = result.get("semantics", "UNSPECIFIED")
    allowed = ("EXACT_DAY", "DATE_RANGE", "MONTH", "MONTH_RANGE", "YEAR", "YEAR_RANGE",
               "SEASON", "DECADE", "APPROXIMATE", "OPEN_ENDED", "UNKNOWN")
    if precision not in allowed or semantics not in ("POINT", "WINDOW", "DURATION", "UNSPECIFIED"):
        raise ValueError("unsupported time precision or semantics")

    def parse_day(value):
        if value is None:
            return None
        if not isinstance(value, str):
            raise ValueError("date must be an ISO day")
        parsed = date.fromisoformat(value)
        if parsed.isoformat() != value:
            raise ValueError("date must be an ISO day")
        return parsed

    start, end = parse_day(result.get("startsOn")), parse_day(result.get("endsOn"))
    if start is not None and end is not None and end < start:
        raise ValueError("inverted date range")
    if precision == "UNKNOWN" and (start is not None or end is not None):
        raise ValueError("unknown dates must not have endpoints")
    if precision not in ("UNKNOWN", "APPROXIMATE", "OPEN_ENDED") and (start is None or end is None):
        raise ValueError("date precision requires both endpoints")
    if precision == "EXACT_DAY" and start != end:
        raise ValueError("exact day requires identical endpoints")
    if precision == "MONTH" and (start.day != 1 or (start.year, start.month) != (end.year, end.month)
                                  or end.day != calendar.monthrange(start.year, start.month)[1]):
        raise ValueError("month must cover the complete calendar month")
    if precision == "YEAR" and (start != date(start.year, 1, 1) or end != date(start.year, 12, 31)):
        raise ValueError("year must cover the complete calendar year")
    return result


def journey_payload(source, resolve, report):
    key = stable_key("journey", source["id"])
    row = {"clientKey": key, "title": source["title"], "time": story_time(source.get("time", {})),
           "orderMode": source.get("orderMode", "UNORDERED"), "visits": [], "legs": [], "orderEdges": []}
    for side in ("origin", "return"):
        if source.get(side + "Label"):
            row.update({side + "Label": source[side + "Label"], side + "Source": "EXPLICIT"})
    keys = {}
    for kind in ("visits", "legs"):
        for member in source.get(kind, []):
            source_id = member["id"]
            if source_id in keys:
                raise ValueError("duplicate member")
            client_key = stable_key(kind, key + "/" + source_id)
            keys[source_id] = client_key
            item = {"clientKey": client_key}
            if kind == "visits":
                place = member["place"]
                place_id = resolve(place)
                if not place_id:
                    raise ValueError("unresolved visit")
                item.update(rawMention=place["name"], geoEntityId=place_id, time=story_time(member.get("time", {})))
            else:
                mode = member.get("travelMode", "UNKNOWN")
                if mode not in ("CAR", "BUS", "TRAIN", "FERRY", "WALKING", "HIKING", "BICYCLE", "COACH",
                                "MOTORCYCLE", "CAMPER", "HELICOPTER", "OTHER", "UNKNOWN"):
                    raise ValueError("unrecognized transport mode")
                item.update(travelMode=mode, direction=member.get("direction", "UNSPECIFIED"))
                if member.get("time"):
                    time = story_time(member["time"])
                    if time.get("precision") not in ("EXACT_DAY", "DATE_RANGE", "MONTH", "MONTH_RANGE", "YEAR",
                                                     "YEAR_RANGE", "SEASON", "DECADE", "APPROXIMATE", "OPEN_ENDED", "UNKNOWN"):
                        raise ValueError("unsupported leg date")
                    item["time"] = time
                for side in ("origin", "destination"):
                    place = member.get(side, {})
                    label = member.get(side + "Label") or place.get("name") or place.get("iata")
                    if label:
                        item[side + "Label"] = label
                        item[side + "Source"] = "EXPLICIT"
                    if place:
                        resolved = resolve(place)
                        if resolved:
                            item[side + "GeoEntityId"] = resolved
                        elif not label:
                            raise ValueError("unresolved endpoint")
                        else:
                            report["label-only leg endpoints"] += 1
            if "orderRank" in member:
                item["orderRank"] = member["orderRank"]
            row[kind].append(item)
    for edge in source.get("orderEdges", []):
        row["orderEdges"].append({"beforeKey": keys[edge["before"]], "afterKey": keys[edge["after"]]})
    return {"operationId": key, "journeys": [row], "passengerNameMatches": True}


def run(args, api):
    byair = load_byair()
    rows = json.loads(args.byair.read_bytes())["rows"]
    byair.validate(rows)
    tvx = json.loads(args.tvx.read_bytes())
    if tvx["format"] != "tripventory" or str(tvx["schemaVersion"]) != "1.1":
        raise ValueError("unsupported journey format")
    journeys = tvx["journeys"]
    if len(set(j["id"] for j in journeys)) != len(journeys):
        raise ValueError("duplicate journey identifiers")
    if not sys.stdin.isatty():
        raise ValueError("A private interactive terminal is required for the code")
    api.call("POST", api.base, getpass.getpass("Demo code: "), exchange=True)
    try:
        _, state = api.call("GET", api.base, exchange=True)
        if state.get("accountId") != str(args.account):
            raise ValueError("unexpected demo account")
        report = collections.Counter()
        prepared = []
        for number, source in enumerate(journeys, 1):
            try:
                prepared.append(journey_payload(source, api.place, report))
            except (ValueError, KeyError, error.HTTPError):
                print("Unresolved or unsupported journey at input row", number, file=sys.stderr)
                report["journeys rejected"] += 1
        flights = [byair.payload(row) for row in rows]
        if report["journeys rejected"] or args.check_only:
            print(json.dumps({"prepared flights": len(flights), "prepared journeys": len(prepared), **report}))
            return int(bool(report["journeys rejected"]))
        for number, (row, payload) in enumerate(zip(rows, flights), 1):
            try:
                status, result = api.call("POST", "/api/v1/flights/manual", payload)
                if row[-1] == "cancelled":
                    path = "/api/v1/flights/" + str(uuid.UUID(result["id"]))
                    _, current = api.call("GET", path)
                    if current["status"] == "PLANNED":
                        api.call("PATCH", path, {"status": "CANCELLED", "expectedVersion": current["rowVersion"]})
                    elif current["status"] != "CANCELLED":
                        raise ValueError("unexpected status")
                report["flights accepted" if status == 201 else "flights duplicate"] += 1
            except (ValueError, KeyError, error.HTTPError):
                print("Flight rejected at input row", number, file=sys.stderr)
                report["flights rejected"] += 1
        for number, payload in enumerate(prepared, 1):
            try:
                _, result = api.call("POST", "/api/v1/stories/commit", payload)
                if len(result["createdJourneyIds"]) != 1 or len(result["createdVisitIds"]) != len(payload["journeys"][0]["visits"]):
                    raise ValueError("unreconciled commit")
                report["journeys duplicate" if result.get("replayed") else "journeys accepted"] += 1
            except (ValueError, KeyError, error.HTTPError):
                print("Journey rejected at input row", number, file=sys.stderr)
                report["journeys rejected"] += 1
        print(json.dumps(dict(sorted(report.items()))))
        return 1 if report["flights rejected"] or report["journeys rejected"] else 0
    finally:
        api.call("POST", api.base + "/logout", exchange=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--account", type=uuid.UUID, required=True)
    parser.add_argument("--byair", type=Path, required=True)
    parser.add_argument("--tvx", type=Path, required=True)
    parser.add_argument("--confirm-passenger", required=True, action="store_true")
    parser.add_argument("--check-only", action="store_true", help="Resolve every input before writing history")
    parser.add_argument("--place-map", type=Path, help="Private JSON map of reviewed place references to canonical UUIDs")
    parser.add_argument("--identity-token-file", type=Path, help="IAM identity token for restricted Cloud Run ingress")
    args = parser.parse_args()
    try:
        identity = args.identity_token_file.read_text().strip() if args.identity_token_file else None
        mappings = json.loads(args.place_map.read_bytes()) if args.place_map else {}
        return run(args, DemoApi(args.origin, identity, mappings))
    except (OSError, ValueError, KeyError, RuntimeError, TypeError):
        print("Import incomplete. Check private inputs, target account and restricted service access.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
