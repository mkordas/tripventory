#!/usr/bin/env python3
"""Compatibility entry point for the UNESCO catalogue generator."""
from pathlib import Path
from runpy import run_path

run_path(str(Path(__file__).with_name("sync-unesco-from-whc.py")), run_name="__main__")
