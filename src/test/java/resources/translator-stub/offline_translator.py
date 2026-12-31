#!/usr/bin/env python3
"""Runs the real tech_book_epub_translator_v5.py offline against a fake LLM HTTP server.

Reads (from environment, not CLI):
  TRANSLATOR_CORE_SCRIPT  absolute path to tech_book_epub_translator_v5.py
  FAKE_LLM_URL            base URL replacing module-level OPENROUTER_URL
"""
from __future__ import annotations

import importlib.util
import os
import sys
from pathlib import Path

def main() -> int:
    core_path = Path(os.environ["TRANSLATOR_CORE_SCRIPT"]).resolve()
    llm_url = os.environ["FAKE_LLM_URL"]

    spec = importlib.util.spec_from_file_location("translator_core", core_path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Nie można załadować skryptu: {core_path}")
    core = importlib.util.module_from_spec(spec)
    # Rejestracja w sys.modules PRZED exec_module jest wymagana przez @dataclass z `from __future__ import annotations`.
    sys.modules[spec.name] = core
    spec.loader.exec_module(core)

    core.OPENROUTER_URL = llm_url
    return int(core.main())


if __name__ == "__main__":
    raise SystemExit(main())