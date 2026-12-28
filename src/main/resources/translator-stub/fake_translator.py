#!/usr/bin/env python3
"""Stub of tech_book_epub_translator_v5.py used by the JobRunner tests.

Mirrors the CLI contract (exactly one action, explicit --project-dir, exit codes 0/1/130)
without touching the network or the real translator.

Behaviour is driven by the STUB_MODE environment variable:

    ok            normal run; project.sqlite3 is recreated and seeded per action
    noop_glossary exit 0 but nothing translated; prints the glossary-approval gate message
    fail          fatal error message, exit 1
    interrupt     KeyboardInterrupt message, exit 130
    sleep         sleeps STUB_SLEEP_MS (default 5000) before doing the work
    flood         writes STUB_FLOOD_MB (default 10) MB of output before finishing
    env_probe     writes <project-dir>/env.json with sorted environment variable names

Optional knobs:

    STUB_PENDING_LEFT  paragraphs left 'pending' after --translate/--all (default 0)
    STUB_EXIT_CODE     force an arbitrary exit code (for ExitCode.UNKNOWN mapping)
    STUB_SLEEP_MS      milliseconds slept in STUB_MODE=sleep (default 5000)
    STUB_FLOOD_MB      megabytes written in STUB_MODE=flood (default 10)
"""

from __future__ import annotations

import argparse
import json
import os
import sqlite3
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
SCHEMA_FILE = SCRIPT_DIR / "schema.sql"

DB_FILE_NAME = "project.sqlite3"
LOG_DIR_NAME = "logs"
LOG_FILE_NAME = "translator.log"

PRIMARY_ACTIONS = (
    "prepare",
    "rescan_blocks",
    "translate",
    "build",
    "inspect",
    "verify_glossary",
    "validate_epub",
    "all",
)

PARAGRAPHS = (
    (1, 0, "/html/body/p[1]", "p", "Example sentence one."),
    (1, 1, "/html/body/p[2]", "p", "Example sentence two with kubectl get pods."),
    (1, 2, "/html/body/p[3]", "p", "Example sentence three."),
    (2, 0, "/html/body/p[1]", "p", "Example sentence four."),
    (2, 1, "/html/body/p[2]", "p", "Example sentence five."),
    (2, 2, "/html/body/p[3]", "h2", "Example heading six."),
)

ALT_TEXTS = (
    (1, "/html/body/img[1]/@alt", "Diagram of a server"),
    (2, "/html/body/img[2]/@alt", "Layered architecture"),
)

DOCUMENTS = ("text/chapter1.xhtml", "text/chapter2.xhtml")


def utc_now() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def emit(level: str, message: str, project_dir: Path) -> None:
    """Writes a line in the script's log format to stdout and to logs/translator.log."""
    line = f"{datetime.now().strftime('%H:%M:%S')} | {level:<8} | {message}"
    print(line, flush=True)
    log_path = project_dir / LOG_DIR_NAME / LOG_FILE_NAME
    try:
        log_path.parent.mkdir(parents=True, exist_ok=True)
        with log_path.open("a", encoding="utf-8") as handle:
            handle.write(line + "\n")
    except OSError:
        pass


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="fake_translator.py", allow_abbrev=False)
    parser.add_argument("epub", type=Path)
    parser.add_argument("--project-dir", type=Path)
    parser.add_argument("--model")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--request-delay", type=float)
    for dest in PRIMARY_ACTIONS:
        parser.add_argument("--" + dest.replace("_", "-"), dest=dest, action="store_true")
    parser.add_argument("--generate-glossary", action="store_true")
    parser.add_argument("--glossary-output", type=Path)
    parser.add_argument("--resume", action="store_true")
    parser.add_argument("--retranslate", action="store_true")
    parser.add_argument("--allow-partial", action="store_true")
    parser.add_argument("--no-epub-utils-validation", action="store_true")
    parser.add_argument("--no-json-repair", action="store_true")
    parser.add_argument("--no-llm-xml-repair", action="store_true")
    parser.add_argument("--no-xml-repair-model", action="store_true")
    parser.add_argument("-v", "--verbose", action="store_true")
    return parser


def validate_actions(parser: argparse.ArgumentParser, args: argparse.Namespace) -> None:
    """Mirrors main() of the real script (l. 3568-3576)."""
    chosen = [dest for dest in PRIMARY_ACTIONS if getattr(args, dest)]
    count = len(chosen)

    if args.generate_glossary:
        if count > 1 or (count == 1 and not (args.prepare or args.all)):
            parser.error("--generate-glossary działa samodzielnie albo z --prepare/--all")
    elif count != 1:
        parser.error("Wybierz dokładnie jedną akcję")

    if args.resume and args.retranslate:
        parser.error("--resume i --retranslate wzajemnie się wykluczają")


def recreate_project_db(project_dir: Path, epub: Path) -> sqlite3.Connection:
    db_path = project_dir / DB_FILE_NAME
    if db_path.exists():
        db_path.unlink()
    conn = sqlite3.connect(db_path)
    conn.executescript(SCHEMA_FILE.read_text(encoding="utf-8"))

    conn.execute(
        "INSERT INTO projects(id, source_epub_path, title, author, source_language, target_language,"
        " opf_path, model, model_is_free, glossary_path, translate_alt, skip_front_matter,"
        " front_matter_until, status, created_at, updated_at)"
        " VALUES(1, ?, 'Stub Book', 'Stub Author', 'en', 'pl', 'OEBPS/content.opf', 'stub/model', 0,"
        " NULL, 1, 1, NULL, 'prepared', ?, ?)",
        (str(epub), utc_now(), utc_now()),
    )
    for index, href in enumerate(DOCUMENTS, start=1):
        conn.execute(
            "INSERT INTO documents(id, spine_index, manifest_id, href, relative_path, media_type,"
            " properties, linear) VALUES(?, ?, ?, ?, ?, 'application/xhtml+xml', '', 1)",
            (index, index - 1, f"doc{index}", href, f"OEBPS/{href}"),
        )
    for document_id, document_index, xpath, tag, text in PARAGRAPHS:
        conn.execute(
            "INSERT INTO paragraphs(document_id, document_index, xpath, tag, source_text, source_markup,"
            " tag_map_json, translated_markup, status, glossary_issues, updated_at)"
            " VALUES(?, ?, ?, ?, ?, ?, ?, NULL, 'pending', NULL, ?)",
            (document_id, document_index, xpath, tag, text, text,
             json.dumps({"version": 2, "tokens": {}}), utc_now()),
        )
    for document_id, xpath, alt in ALT_TEXTS:
        conn.execute(
            "INSERT INTO alt_texts(document_id, xpath, source_alt, translated_alt, status, updated_at)"
            " VALUES(?, ?, ?, NULL, 'pending', ?)",
            (document_id, xpath, alt, utc_now()),
        )
    conn.commit()
    return conn


def set_status(conn: sqlite3.Connection, status: str) -> None:
    conn.execute("UPDATE projects SET status=?, updated_at=? WHERE id=1", (status, utc_now()))


def apply_translated(conn: sqlite3.Connection, pending_left: int) -> None:
    ids = [row[0] for row in conn.execute("SELECT id FROM paragraphs ORDER BY id").fetchall()]
    keep_pending = set(ids[len(ids) - pending_left:]) if pending_left > 0 else set()
    for paragraph_id in ids:
        if paragraph_id in keep_pending:
            continue
        conn.execute(
            "UPDATE paragraphs SET status='translated',"
            " translated_markup = source_markup || ' [tłumaczenie]', updated_at=? WHERE id=?",
            (utc_now(), paragraph_id),
        )
    for position, (alt_id,) in enumerate(conn.execute("SELECT id FROM alt_texts ORDER BY id").fetchall()):
        if position < len(ALT_TEXTS) - pending_left:
            conn.execute(
                "UPDATE alt_texts SET status='translated',"
                " translated_alt = source_alt || ' [tłumaczenie]', updated_at=? WHERE id=?",
                (utc_now(), alt_id),
            )
    for batch in ((1, 3), (4, 6)):
        conn.execute(
            "INSERT INTO requests_log(request_kind, document_id, batch_start, batch_end, model,"
            " prompt_hash, input_chars, output_chars, http_status, status, error, created_at)"
            " VALUES('translate_batch', 1, ?, ?, 'stub/model', ?, 1200, 800, 200, 'success', NULL, ?)",
            (str(batch[0]), str(batch[1]), f"stubhash{batch[0]}", utc_now()),
        )
    set_status(conn, "translation_incomplete")


def apply_built(conn: sqlite3.Connection) -> None:
    pending = conn.execute("SELECT COUNT(*) FROM paragraphs WHERE status='pending'").fetchone()[0]
    set_status(conn, "built_partial" if pending else "built")


def write_glossary(args: argparse.Namespace, project_dir: Path) -> None:
    payload = {"entries": [{"source_term": "server", "target": "serwer", "decision": "translate"}]}
    target = args.glossary_output or (project_dir / "glossary_draft.json")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")


def flood(project_dir: Path) -> None:
    megabytes = int(os.environ.get("STUB_FLOOD_MB", "10"))
    chunk = "x" * 1023 + "\n"
    for _ in range(megabytes * 512):
        sys.stdout.write(chunk)
        sys.stderr.write(chunk)
    sys.stdout.flush()
    sys.stderr.flush()
    emit("INFO", f"flood: {megabytes} MB wypisane na stdout i stderr", project_dir)


def finish(code: int) -> int:
    forced = os.environ.get("STUB_EXIT_CODE")
    return int(forced) if forced else code


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    validate_actions(parser, args)

    epub = args.epub.expanduser().resolve()
    project_dir = (
        args.project_dir.expanduser().resolve()
        if args.project_dir
        else epub.with_name(f"{epub.stem}_translation").resolve()
    )
    project_dir.mkdir(parents=True, exist_ok=True)

    mode = os.environ.get("STUB_MODE", "ok")

    if mode == "env_probe":
        (project_dir / "env.json").write_text(
            json.dumps(sorted(os.environ), ensure_ascii=False, indent=2), encoding="utf-8"
        )
        emit("INFO", f"env_probe: {len(os.environ)} zmiennych środowiskowych", project_dir)
        return finish(0)

    if mode == "sleep":
        delay_ms = int(os.environ.get("STUB_SLEEP_MS", "5000"))
        emit("INFO", f"sleep: {delay_ms} ms", project_dir)
        time.sleep(delay_ms / 1000.0)

    if mode == "fail":
        emit("ERROR", "Błąd krytyczny: stub failure (STUB_MODE=fail)", project_dir)
        return finish(1)

    if mode == "interrupt":
        emit("ERROR", "Przerwano; zatwierdzone jednostki są w SQLite", project_dir)
        return finish(130)

    if mode == "flood":
        flood(project_dir)

    if mode == "noop_glossary":
        conn = recreate_project_db(project_dir, epub)
        conn.close()
        emit("WARNING", "Szkic wymaga zatwierdzenia; zatrzymuję przed tłumaczeniem", project_dir)
        return finish(0)

    conn = recreate_project_db(project_dir, epub)
    try:
        if args.translate or args.all:
            emit("INFO", "-> Wysyłam zapytanie: translate_batch (dok=1, blok 1-3, "
                         "model=stub/model, próba 1/4, prompt=1200 znaków).", project_dir)
            apply_translated(conn, int(os.environ.get("STUB_PENDING_LEFT", "0")))
            emit("INFO", "<- translate_batch HTTP 200 w 0.0s (próba 1/4)", project_dir)
        if args.build or args.all:
            apply_built(conn)
        if args.generate_glossary:
            write_glossary(args, project_dir)
            emit("INFO", "Szkic glosariusza zapisany", project_dir)
        conn.commit()
    finally:
        conn.close()

    emit("INFO", f"Gotowe: akcja {'/'.join(d for d in PRIMARY_ACTIONS if getattr(args, d)) or 'glosariusz'}",
         project_dir)
    return finish(0)


if __name__ == "__main__":
    raise SystemExit(main())