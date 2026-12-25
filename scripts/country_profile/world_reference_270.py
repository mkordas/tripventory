"""Combined honest reference table covering all 216 remaining canonical destinations."""

from __future__ import annotations

from world_ref_a_l import WORLD_REF_A_L
from world_ref_m_z import WORLD_REF_M_Z

WORLD_REF_270: dict[str, tuple] = {**WORLD_REF_A_L, **WORLD_REF_M_Z}

UNINHABITED_OR_NON_CIVILIAN = {"ATA", "BVT", "HMD", "ATF", "SGS", "IOT", "UMI"}


def units_for_overall(overall: str) -> tuple[str, str, str, str, str, str, str]:
    if overall == "IMPERIAL":
        return ("IMPERIAL", "mi", "mph", "°F", "in", "lb", "US gal")
    if overall == "MIXED":
        return ("MIXED", "mi", "mph", "°C", "cm", "kg", "L")
    if overall == "METRIC":
        return ("METRIC", "km", "km/h", "°C", "cm", "kg", "L")
    return ("UNKNOWN", "", "", "", "", "", "")
