#!/usr/bin/env python3
"""Offline ES5 syntax guard for the injected WebView page scripts.

Usage:
    python3 scripts/check-es5.py                # scans assets/js/*.js + js-src/gemini_ui_fixes/*.js
    python3 scripts/check-es5.py FILE [FILE...] # scans the given files instead

Only Python 3 standard library is used. The scanner is a small state machine that
skips line comments, block comments, single/double-quoted strings and regular
expression literals, then reports:
  1. unbalanced (), {} or [];
  2. ES6+ syntax that the Android WebView (Chrome 37-50 era) cannot parse:
     const / let / class / async / await / yield keywords, arrow functions (=>),
     template literals (backticks), optional chaining (?.), nullish coalescing (??)
     and spread/rest (...).

Exit status: 0 when every file passes, 1 when any violation is found, 2 on usage
errors (missing file, no JS files found).
"""

import sys
from pathlib import Path

FORBIDDEN_KEYWORDS = {"const", "let", "class", "async", "await", "yield"}

# Punctuators after which a "/" starts a regular expression literal instead of
# being a division operator.
REGEX_PRECEDING_PUNCT = set("([{,;=:?!=&|+-*%^~<>}")
# "}" is treated as statement-ending so a regex may follow a block; division
# never directly follows "}" in valid ES5.
REGEX_PRECEDING_PUNCT.add("}")

# Multi-character operators after which a "/" also starts a regex literal.
REGEX_PRECEDING_MULTI_PUNCT = {
    "&&", "||", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "&=",
    "|=", "^=", "<<", ">>", ">>>", "===", "!==", "**", "**=", "<<=", ">>=",
    ">>>=",
}

# Keywords after which a "/" starts a regular expression literal.
REGEX_PRECEDING_KEYWORDS = {
    "return", "typeof", "instanceof", "in", "of", "new", "delete", "void",
    "throw", "case", "do", "else", "yield", "await",
}

# Multi-character punctuators, longest first. The first four are ES6+ violations.
MULTI_PUNCTUATORS = [
    ">>>=", "===", "!==", ">>>", "<<=", ">>=", "**=",
    "...", "=>", "?.", "??",
    "++", "--", "&&", "||", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=",
    "%=", "&=", "|=", "^=", "<<", ">>", "**",
]
VIOLATING_PUNCTUATORS = {
    "...": "spread/rest operator '...'",
    "=>": "arrow function '=>'",
    "?.": "optional chaining '?.'",
    "??": "nullish coalescing '??'",
}


def is_ident_start(ch):
    return ch.isalpha() or ch in "_$"


def is_ident_part(ch):
    return ch.isalnum() or ch in "_$"


def pos_of(src, idx):
    line = src.count("\n", 0, idx) + 1
    col = idx - src.rfind("\n", 0, idx)
    return line, col


def regex_allowed_after(prev):
    """Return True when a "/" may start a regex literal after prev token."""
    if prev is None:
        return True
    kind, value = prev
    if kind == "punct":
        return value in REGEX_PRECEDING_PUNCT or value in REGEX_PRECEDING_MULTI_PUNCT
    if kind == "keyword":
        return value in REGEX_PRECEDING_KEYWORDS
    return False


def check_source(src, filename):
    """Return a list of (line, col, message) violations for one file."""
    problems = []
    n = len(src)
    i = 0
    prev = None  # (kind, value) of the last significant token
    brackets = []  # stack of (open_char, index)
    matching = {")": "(", "}": "{", "]": "["}

    def report(idx, message):
        line, col = pos_of(src, idx)
        problems.append((line, col, message))

    while i < n:
        ch = src[i]

        # Whitespace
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
            if j < 0:
                report(i, "unterminated block comment")
                i = n
                break
            i = j + 2
            continue

        # String literals
        if ch in ("'", '"'):
            quote = ch
            j = i + 1
            closed = False
            while j < n:
                c = src[j]
                if c == "\\":
                    j += 2
                    continue
                if c == quote:
                    j += 1
                    closed = True
                    break
                if c == "\n":
                    break
                j += 1
            if not closed:
                report(i, "unterminated string literal")
            prev = ("string", "")
            i = j
            continue

        # Template literal (backtick) - forbidden ES6+
        if ch == "`":
            report(i, "template literal (backtick) is ES6+")
            j = i + 1
            while j < n:
                c = src[j]
                if c == "\\":
                    j += 2
                    continue
                if c == "`":
                    j += 1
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
                closed = False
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
                        closed = True
                        break
                    if c == "\n":
                        break
                    j += 1
                if not closed:
                    report(i, "unterminated regular expression literal")
                else:
                    while j < n and src[j].isalpha():
                        j += 1
                prev = ("regex", "")
                i = j
                continue
            prev = ("punct", "/")
            i += 1
            continue

        # Numbers (including ".5" and hex / exponent forms)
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
        if is_ident_start(ch):
            j = i + 1
            while j < n and is_ident_part(src[j]):
                j += 1
            word = src[i:j]
            is_property = prev is not None and prev[0] == "punct" and prev[1] == "."
            # Object key form (`let: ...`) is not a keyword usage.
            k = j
            while k < n and src[k] in " \t":
                k += 1
            is_object_key = k < n and src[k] == ":"
            if word in FORBIDDEN_KEYWORDS:
                if not is_property and not is_object_key:
                    report(i, "ES6+ keyword '%s' is not allowed in ES5" % word)
            # NH-03: Catch undefined registry prefix typo `REG.` (must be `DOM_REG.` or `I18N_REG.`).
            if word == "REG" and not is_property and not is_object_key and k < n and src[k] == ".":
                report(i, "undefined registry symbol 'REG.' (use 'DOM_REG.' or 'I18N_REG.')")
            prev = ("keyword", word) if word in FORBIDDEN_KEYWORDS or word in REGEX_PRECEDING_KEYWORDS else ("ident", word)
            i = j
            continue

        # Multi-character punctuators
        matched = None
        for op in MULTI_PUNCTUATORS:
            if src.startswith(op, i):
                matched = op
                break
        if matched is not None:
            if matched in VIOLATING_PUNCTUATORS:
                report(i, "ES6+ syntax not allowed: %s" % VIOLATING_PUNCTUATORS[matched])
            prev = ("punct", matched)
            i += len(matched)
            continue

        # Brackets
        if ch in "({[":
            brackets.append((ch, i))
            prev = ("punct", ch)
            i += 1
            continue
        if ch in ")}]":
            if not brackets:
                report(i, "unmatched closing '%s'" % ch)
            elif brackets[-1][0] != matching[ch]:
                open_ch, open_idx = brackets[-1]
                line, col = pos_of(src, open_idx)
                report(
                    i,
                    "mismatched '%s' (opened with '%s' at line %d:%d)" % (ch, open_ch, line, col),
                )
                brackets.pop()
            else:
                brackets.pop()
            prev = ("punct", ch)
            i += 1
            continue

        # Any other single-character punctuator
        prev = ("punct", ch)
        i += 1

    for open_ch, open_idx in brackets:
        line, col = pos_of(src, open_idx)
        problems.append((line, col, "unclosed '%s'" % open_ch))

    problems.sort(key=lambda item: (item[0], item[1]))
    return problems


def main(argv):
    script_dir = Path(__file__).resolve().parent
    repo_root = script_dir.parent

    if len(argv) > 1:
        files = [Path(arg) for arg in argv[1:]]
    else:
        js_dir = repo_root / "app" / "src" / "main" / "assets" / "js"
        files = sorted(js_dir.glob("*.js"))
        # The split source modules are pure IIFE function-body fragments: their
        # top-level early returns are only valid once build-js.py wraps them, so
        # node --check must stay limited to the assembled assets/js/*.js. This
        # scanner only enforces ES5 tokens/brackets and handles fragments fine.
        module_dir = repo_root / "app" / "src" / "main" / "js-src" / "gemini_ui_fixes"
        files.extend(sorted(module_dir.glob("*.js")))
        if not files:
            print("ERROR: no JS files found under %s" % js_dir, file=sys.stderr)
            return 2

    missing = [str(f) for f in files if not f.is_file()]
    if missing:
        for m in missing:
            print("ERROR: file not found: %s" % m, file=sys.stderr)
        return 2

    total_problems = 0
    print("check-es5.py: scanning %d file(s)" % len(files))
    for path in files:
        try:
            src = path.read_text(encoding="utf-8")
        except OSError as exc:
            print("ERROR: cannot read %s: %s" % (path, exc), file=sys.stderr)
            return 2
        problems = check_source(src, str(path))
        if problems:
            total_problems += len(problems)
            print("  FAIL %s (%d problem(s))" % (path, len(problems)))
            for line, col, message in problems:
                print("    %s:%d:%d: %s" % (path, line, col, message))
        else:
            lines = src.count("\n") + 1
            print("  OK   %s (%d lines)" % (path, lines))

    if total_problems:
        print("FAILED: %d ES5 violation(s) found" % total_problems)
        return 1
    print("PASSED: all files are valid ES5 syntax")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
