#!/usr/bin/env python3
"""Deterministic builder/verifier for the split gemini_ui_fixes.js bundles.

The page script is authored as six pure function-body ES5 modules under
app/src/main/js-src/gemini_ui_fixes/. This script validates those modules and
wraps them in the single outer IIFE that is deployed to
app/src/main/assets/js/gemini_ui_fixes.js.

Usage:
    python3 scripts/build-js.py           # rebuild the generated asset
    python3 scripts/build-js.py --check   # verify the asset is in sync

Only Python 3 standard library is used. Exit codes: 0 ok, 1 validation or sync
failure, 2 usage error.
"""

import argparse
import difflib
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SRC_DIR = REPO_ROOT / "app" / "src" / "main" / "js-src" / "gemini_ui_fixes"
OUT_FILE = REPO_ROOT / "app" / "src" / "main" / "assets" / "js" / "gemini_ui_fixes.js"

# Fixed load order. Never replace this with a filesystem glob: ordering is part
# of the runtime contract (all modules share one lexical scope inside the IIFE).
MODULE_ORDER = [
    "01_registry_and_state.js",
    "02_upload_and_preupload.js",
    "03_theme_and_layout.js",
    "04_mcp_and_dialogs.js",
    "05_model_catalog_and_switcher.js",
    "06_bootstrap_and_observer.js",
]

HEADER = (
    "/* AUTO-GENERATED FILE \u2014 DO NOT EDIT DIRECTLY!\n"
    " * Source modules: app/src/main/js-src/gemini_ui_fixes/*.js\n"
    " * Rebuild with:   python3 scripts/build-js.py\n"
    " * Verify with:    python3 scripts/build-js.py --check\n"
    " */\n"
)

REGEX_PRECEDING_PUNCT = set("([{,;=:?!=&|+-*%^~<>}")
REGEX_PRECEDING_MULTI_PUNCT = {
    "&&", "||", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "&=",
    "|=", "^=", "<<", ">>", ">>>", "===", "!==", "**", "**=", "<<=", ">>=",
    ">>>=",
}
REGEX_PRECEDING_KEYWORDS = {
    "return", "typeof", "instanceof", "in", "of", "new", "delete", "void",
    "throw", "case", "do", "else", "yield", "await",
}

WRAP_OPEN_RE = re.compile(r"^\(\s*function\s*\(\s*\)\s*\{\s*$")
WRAP_CLOSE_RE = re.compile(r"^\}\)\(\s*\)\s*;\s*$")


def rel(path):
    try:
        return path.relative_to(REPO_ROOT).as_posix()
    except ValueError:
        return str(path)


def regex_allowed_after(prev):
    if prev is None:
        return True
    kind, value = prev
    if kind == "punct":
        return value in REGEX_PRECEDING_PUNCT or value in REGEX_PRECEDING_MULTI_PUNCT
    if kind == "keyword":
        return value in REGEX_PRECEDING_KEYWORDS
    return False


def scan_top_level_decls(src):
    """Return [(kind, name, line)] for var/function declarations at brace depth 0.

    Strings, comments and regular expression literals are skipped so braces or
    keywords inside them can never confuse the depth tracking.
    """
    decls = []
    n = len(src)
    i = 0
    depth = 0
    prev = None

    while i < n:
        ch = src[i]

        if ch in " \t\r\n\f\v\u00a0\ufeff":
            i += 1
            continue

        # Comments
        if ch == "/" and i + 1 < n and src[i + 1] == "/":
            j = src.find("\n", i + 2)
            i = n if j < 0 else j
            continue
        if ch == "/" and i + 1 < n and src[i + 1] == "*":
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
            continue

        # String literals
        if ch in ("'", '"'):
            quote = ch
            j = i + 1
            while j < n:
                c = src[j]
                if c == "\\":
                    j += 2
                    continue
                if c == quote:
                    j += 1
                    break
                if c == "\n":
                    break
                j += 1
            prev = ("string", "")
            i = j
            continue

        # Regular expression literal or division operator
        if ch == "/":
            if regex_allowed_after(prev):
                j = i + 1
                in_class = False
                while j < n:
                    c = src[j]
                    if c == "\\":
                        j += 2
                        continue
                    if c == "[":
                        in_class = True
                        j += 1
                        continue
                    if c == "]":
                        in_class = False
                        j += 1
                        continue
                    if c == "/" and not in_class:
                        j += 1
                        break
                    if c == "\n":
                        break
                    j += 1
                while j < n and src[j].isalpha():
                    j += 1
                prev = ("regex", "")
                i = j
                continue
            prev = ("punct", "/")
            i += 1
            continue

        # Numbers
        if ch.isdigit() or (ch == "." and i + 1 < n and src[i + 1].isdigit()):
            j = i
            if src[j] == ".":
                j += 1
            while j < n:
                c = src[j]
                if c in "eE" and j + 1 < n and src[j + 1] in "+-":
                    j += 2
                    continue
                if c.isalnum() or c in "._":
                    j += 1
                    continue
                break
            prev = ("number", "")
            i = j
            continue

        # Identifiers and keywords
        if ch.isalpha() or ch in "_$":
            j = i + 1
            while j < n and (src[j].isalnum() or src[j] in "_$"):
                j += 1
            word = src[i:j]
            if depth == 0 and word == "var":
                k = j
                while k < n and src[k] in " \t\r\n":
                    k += 1
                if k < n and (src[k].isalpha() or src[k] in "_$"):
                    m = k + 1
                    while m < n and (src[m].isalnum() or src[m] in "_$"):
                        m += 1
                    decls.append(("var", src[k:m], src.count("\n", 0, i) + 1))
            elif depth == 0 and word == "function":
                is_decl = prev is None or prev == ("punct", ";") or prev == ("punct", "}")
                if is_decl:
                    k = j
                    while k < n and src[k] in " \t\r\n":
                        k += 1
                    if k < n and (src[k].isalpha() or src[k] in "_$"):
                        m = k + 1
                        while m < n and (src[m].isalnum() or src[m] in "_$"):
                            m += 1
                        decls.append(("function", src[k:m], src.count("\n", 0, i) + 1))
            if word in REGEX_PRECEDING_KEYWORDS:
                prev = ("keyword", word)
            else:
                prev = ("ident", word)
            i = j
            continue

        if ch == "{":
            depth += 1
            prev = ("punct", "{")
            i += 1
            continue
        if ch == "}":
            if depth > 0:
                depth -= 1
            prev = ("punct", "}")
            i += 1
            continue

        prev = ("punct", ch)
        i += 1

    return decls


def validate_sources():
    """Load and validate all modules. Returns (modules, errors)."""
    modules = {}
    errors = []
    crlf_files = []

    for name in MODULE_ORDER:
        path = SRC_DIR / name
        if not path.is_file():
            errors.append("ERROR: missing source module: %s" % rel(path))
            continue
        data = path.read_bytes()
        if b"\r\n" in data:
            crlf_files.append(rel(path))
        if data.startswith(b"\xef\xbb\xbf"):
            errors.append("ERROR: UTF-8 BOM is not allowed: %s" % rel(path))
        try:
            text = data.decode("utf-8")
        except UnicodeDecodeError as exc:
            errors.append("ERROR: %s is not valid UTF-8: %s" % (rel(path), exc))
            continue
        modules[name] = text

    if crlf_files:
        errors.append(
            "ERROR (CRLF): source module(s) contain CRLF (\\r\\n) line endings:\n"
            + "\n".join("  - %s" % f for f in crlf_files)
            + "\nAll js-src modules must use pure LF (\\n). Convert them to LF and re-run."
        )

    # Reject any accidental outer IIFE wrapper inside a module body.
    for name in MODULE_ORDER:
        text = modules.get(name)
        if text is None:
            continue
        for lineno, line in enumerate(text.split("\n"), 1):
            stripped = line.strip()
            if WRAP_OPEN_RE.match(stripped) or WRAP_CLOSE_RE.match(stripped):
                errors.append(
                    "ERROR: %s:%d contains an outer IIFE wrapper line (%r); "
                    "modules must be pure function-body fragments."
                    % (rel(SRC_DIR / name), lineno, stripped)
                )

    # Cross-module duplicate top-level var/function declarations.
    seen = {}
    for name in MODULE_ORDER:
        text = modules.get(name)
        if text is None:
            continue
        for kind, decl_name, lineno in scan_top_level_decls(text):
            if decl_name in seen:
                first_name, first_kind, first_line = seen[decl_name]
                errors.append(
                    "ERROR: duplicate top-level %s declaration '%s':\n"
                    "  first:  %s:%d\n"
                    "  second: %s:%d"
                    % (
                        kind,
                        decl_name,
                        rel(SRC_DIR / first_name),
                        first_line,
                        rel(SRC_DIR / name),
                        lineno,
                    )
                )
            else:
                seen[decl_name] = (name, kind, lineno)

    return modules, errors


def assemble(modules):
    parts = [HEADER, "(function () {\n", "  'use strict';\n", "\n"]
    for name in MODULE_ORDER:
        body = modules[name].replace("\r\n", "\n")
        if not body.endswith("\n"):
            body += "\n"
        parts.append("// === MODULE: %s ===\n" % name)
        parts.append(body)
    parts.append("})();\n")
    return "".join(parts)


def print_errors(errors):
    for err in errors:
        print(err, file=sys.stderr)


def print_diff(actual_text, expected_text):
    diff = list(
        difflib.unified_diff(
            actual_text.splitlines(),
            expected_text.splitlines(),
            fromfile=rel(OUT_FILE) + " (on disk)",
            tofile=rel(OUT_FILE) + " (expected from js-src)",
            lineterm="",
        )
    )
    limit = 160
    for line in diff[:limit]:
        print(line)
    if len(diff) > limit:
        print("... diff truncated (%d additional line(s))" % (len(diff) - limit))


def run_check():
    modules, errors = validate_sources()
    if errors:
        print_errors(errors)
        return 1

    expected = assemble(modules)
    expected_bytes = expected.encode("utf-8")

    if not OUT_FILE.is_file():
        print("ERROR: generated bundle is missing: %s" % rel(OUT_FILE), file=sys.stderr)
        print("Run: python3 scripts/build-js.py", file=sys.stderr)
        return 1

    actual_bytes = OUT_FILE.read_bytes()
    if b"\r\n" in actual_bytes:
        print(
            "ERROR (CRLF): %s contains CRLF (\\r\\n) line endings.\n"
            "The generated bundle must use pure LF (\\n).\n"
            "Run: python3 scripts/build-js.py" % rel(OUT_FILE),
            file=sys.stderr,
        )
        return 1

    if actual_bytes != expected_bytes:
        print(
            "ERROR: %s is out of sync with app/src/main/js-src/gemini_ui_fixes/*.js"
            % rel(OUT_FILE),
            file=sys.stderr,
        )
        print_diff(actual_bytes.decode("utf-8", "replace"), expected)
        print("Run: python3 scripts/build-js.py", file=sys.stderr)
        return 1

    print(
        "OK: %s matches %d modules (%d bytes, %d lines)"
        % (rel(OUT_FILE), len(MODULE_ORDER), len(expected_bytes), expected.count("\n"))
    )
    return 0


def run_build():
    modules, errors = validate_sources()
    if errors:
        print_errors(errors)
        return 1

    expected = assemble(modules)
    expected_bytes = expected.encode("utf-8")
    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = OUT_FILE.with_name(OUT_FILE.name + ".tmp")
    tmp_path.write_bytes(expected_bytes)
    tmp_path.replace(OUT_FILE)
    print(
        "WROTE: %s (%d bytes, %d lines) from %d modules"
        % (rel(OUT_FILE), len(expected_bytes), expected.count("\n"), len(MODULE_ORDER))
    )
    return 0


def main(argv):
    parser = argparse.ArgumentParser(
        description="Build or verify app/src/main/assets/js/gemini_ui_fixes.js from js-src modules."
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="verify the generated asset matches the source modules without writing anything",
    )
    args = parser.parse_args(argv[1:])
    if args.check:
        return run_check()
    return run_build()


if __name__ == "__main__":
    sys.exit(main(sys.argv))
