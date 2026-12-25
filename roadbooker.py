#!/usr/bin/env python3
"""Thin wrapper delegating to roadbooker.cli.main()."""

from roadbooker.cli import main

if __name__ == "__main__":
    raise SystemExit(main())
