#!/usr/bin/env python3
"""Import old scoping questionnaires from a spreadsheet into Faction application surveys.

Usage:
    python3 scripts/import_survey_answers.py FILE --url https://faction.example.com \
        [--api-key KEY | env FACTION_API_KEY] [--dry-run] [--sheet NAME] \
        [--title-column Title] [--key-column "APMS ID"] \
        [--skip-columns-containing Completeness] [--completed-by Imported] [--insecure]

FILE is an .xlsx workbook (first sheet unless --sheet is given; needs `pip install openpyxl`)
or a .csv file. The first row holds the headings. Each row is one questionnaire:

  * the title column names the survey template (created in Faction if it does not exist);
  * the key column is the application's App ID in Faction;
  * columns whose heading contains the skip text (default "Completeness") are ignored;
  * every other column is a question, in sheet order, its heading being the question text.

Blank cells and " -Not Set-" are sent as no answer. Rows with a blank key are skipped.

When the same (title, key) appears on more than one row, the LAST row in the file wins: the export
has no date, so "latest" cannot be known any other way. The summary reports how many rows were
collapsed this way.

Rows are grouped by (title, key) ignoring case and surrounding spaces, so "VA Questionnaire" /
"va questionnaire " and "app-1" / "APP-1" collapse into one application, sent as the last row wrote them.

Re-running is safe: the server matches templates, questions and surveys by name, so importing the
same file again gives the same result, and a fixed spreadsheet simply overwrites the answers it
contains. Use --dry-run first to see what would be created or updated and any warnings, without
saving anything.

WARNING: a blank cell in a re-imported sheet clears that answer in Faction, so re-import only sheets
the team means as the source of truth.

Authentication: a Faction API key (or a login JWT) sent as "Authorization: Bearer <key>". The key
needs the survey template permissions (survey:edit, plus survey:create when a template is new).
"""

import argparse
import csv
import datetime
import json
import os
import re
import ssl
import sys
import urllib.error
import urllib.request
from collections import OrderedDict

NOT_SET = "-not set-"
IMPORT_PATH = "/api/v1/application-surveys/import"


# ---------------------------------------------------------------- reading

class StopRun(Exception):
    """A failure that makes every later request pointless (bad credentials, missing permission)."""


def read_csv(path):
    """Rows of a CSV file: UTF-8 (with or without BOM), falling back to Windows-1252 (Excel's default)."""
    for encoding in ("utf-8-sig", "cp1252"):
        try:
            with open(path, newline="", encoding=encoding) as handle:
                table = list(csv.reader(handle))
        except UnicodeDecodeError:
            continue
        if encoding != "utf-8-sig":
            print("Note: %s is not UTF-8; read it as Windows-1252 (cp1252)." % path, file=sys.stderr)
        return table
    sys.exit("Could not read %s as UTF-8 or Windows-1252. Save it as 'CSV UTF-8' and try again." % path)


_ZERO_FORMAT = re.compile(r"^0+$")


def zero_padded(value, number_format):
    """A numeric key formatted like "00000" as the text Excel shows (1188 -> "01188"), else None."""
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    if isinstance(value, float) and not value.is_integer():
        return None
    if not number_format or not _ZERO_FORMAT.match(number_format):
        return None
    return str(int(value)).zfill(len(number_format))


def read_table(path, sheet=None, key_column=None):
    """
    Return (headers, rows): the first row as headings and every later row, as raw cell values.
    In an .xlsx, a numeric cell in the key column with an all-zeros number format ("00000") is
    returned zero-padded as text, the way Excel displays it, so App IDs keep their leading zeros.
    """
    if path.lower().endswith(".csv"):
        table = read_csv(path)
    else:
        try:
            import openpyxl
        except ImportError:
            sys.exit("Reading .xlsx files needs openpyxl: pip install openpyxl")
        workbook = openpyxl.load_workbook(path, read_only=True, data_only=True)
        try:
            worksheet = workbook[sheet] if sheet else workbook.worksheets[0]
        except KeyError:
            sys.exit("No sheet named %r (sheets: %s)" % (sheet, ", ".join(workbook.sheetnames)))
        table = []
        key_index = None
        for row in worksheet.iter_rows():
            values = [cell.value for cell in row]
            if not table:
                if key_column is not None:
                    key_index = find_column(["" if v is None else str(v) for v in values], key_column)
            elif key_index is not None and key_index < len(row):
                padded = zero_padded(values[key_index], getattr(row[key_index], "number_format", None))
                if padded is not None:
                    values[key_index] = padded
            table.append(values)
        workbook.close()
    if not table:
        return [], []
    headers = ["" if h is None else str(h).strip() for h in table[0]]
    return headers, table[1:]


def clean_cell(value):
    """A cell as the text to send: ints without ".0", dates in ISO form, blank and -Not Set- as ""."""
    if value is None:
        return ""
    if isinstance(value, bool):
        return "Yes" if value else "No"
    if isinstance(value, float):
        # Integral floats lose their ".0"; others are cut to 10 significant digits (0.1+0.2 -> "0.3").
        return str(int(value)) if value.is_integer() else format(value, ".10g")
    if isinstance(value, datetime.datetime):
        if value.time() == datetime.time(0, 0):
            return value.date().isoformat()
        return value.isoformat()
    if isinstance(value, (datetime.date, datetime.time)):
        return value.isoformat()
    text = str(value).strip()
    if text.lower() == NOT_SET:
        return ""
    return text


def find_column(headers, name):
    wanted = name.strip().lower()
    for index, heading in enumerate(headers):
        if heading.strip().lower() == wanted:
            return index
    return None


def question_columns(headers, title_index, key_index, skip_text):
    """Indexes of the question columns: everything but title, key, skipped and unnamed columns."""
    skip = (skip_text or "").strip().lower()
    columns = []
    for index, heading in enumerate(headers):
        if index in (title_index, key_index) or not heading:
            continue
        if skip and skip in heading.lower():
            continue
        columns.append(index)
    return columns


def group_key(title, key):
    """Rows that differ only in case or surrounding spaces belong to the same questionnaire."""
    return title.strip().casefold(), key.strip().casefold()


def group_rows(headers, rows, title_index, key_index, columns):
    """
    Build one payload per (title, key), compared case- and space-insensitively. The last row in
    the file wins, and its own title and key text are the ones sent; groups are ordered by the
    position of their last row. Returns (groups, duplicates, blank_key_rows, blank_title_keys),
    where groups maps group_key(...) to {"title", "key", "answers"} and answers is the list of
    {"question", "answer"} dicts.
    """
    groups = OrderedDict()
    duplicates = 0
    blank_key_rows = 0
    blank_title_keys = []
    for row in rows:
        cells = list(row) + [None] * (len(headers) - len(row))
        key = clean_cell(cells[key_index])
        if not key:
            if any(clean_cell(c) for c in cells):
                blank_key_rows += 1
            continue
        title = clean_cell(cells[title_index])
        if not title:
            blank_title_keys.append(key)
            continue
        answers = [{"question": headers[i], "answer": clean_cell(cells[i])} for i in columns]
        group = group_key(title, key)
        if group in groups:
            duplicates += 1
            del groups[group]
        groups[group] = {"title": title, "key": key, "answers": answers}
    return groups, duplicates, blank_key_rows, blank_title_keys


# ---------------------------------------------------------------- sending

def post_import(base_url, api_key, payload, dry_run, insecure):
    """POST one application's answers. Returns (status, body dict)."""
    url = base_url.rstrip("/") + IMPORT_PATH + ("?dryRun=true" if dry_run else "")
    request = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        method="POST",
        headers={
            "Content-Type": "application/json",
            "Accept": "application/json",
            "Authorization": "Bearer " + api_key,
        },
    )
    context = ssl._create_unverified_context() if insecure else None
    try:
        with urllib.request.urlopen(request, context=context, timeout=60) as response:
            status, text = response.status, response.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode("utf-8", "replace")
    try:
        body = json.loads(text) if text.strip() else {}
    except ValueError:
        body = {"message": text.strip()[:300]}
    if not isinstance(body, dict):
        body = {"message": str(body)[:300]}
    if status in (401, 403):
        raise StopRun("%d %s: %s" % (
            status, "the API key was not accepted" if status == 401
            else "the API key is invalid or lacks permission (needs survey:edit, and survey:create for new templates)",
            body.get("message") or body.get("error") or ""))
    return status, body


def main(argv=None):
    parser = argparse.ArgumentParser(description="Import questionnaire answers into Faction application surveys.")
    parser.add_argument("file", help=".xlsx or .csv file")
    parser.add_argument("--url", required=True, help="Faction base URL, e.g. https://faction.example.com")
    parser.add_argument("--api-key", default=os.environ.get("FACTION_API_KEY"),
                        help="API key (default: $FACTION_API_KEY)")
    parser.add_argument("--dry-run", action="store_true", help="report what would happen; save nothing")
    parser.add_argument("--sheet", help="sheet name (default: the first sheet)")
    parser.add_argument("--title-column", default="Title")
    parser.add_argument("--key-column", default="APMS ID")
    parser.add_argument("--skip-columns-containing", default="Completeness")
    parser.add_argument("--completed-by", help='name recorded on new surveys (server default "Imported")')
    parser.add_argument("--insecure", action="store_true", help="do not verify the TLS certificate")
    args = parser.parse_args(argv)

    if not args.api_key:
        parser.error("an API key is required (--api-key or FACTION_API_KEY)")

    headers, rows = read_table(args.file, args.sheet, args.key_column)
    title_index = find_column(headers, args.title_column)
    key_index = find_column(headers, args.key_column)
    if title_index is None or key_index is None:
        missing = [n for n, i in ((args.title_column, title_index), (args.key_column, key_index)) if i is None]
        sys.exit("Column(s) not found: %s. Headings: %s" % (", ".join(missing), ", ".join(headers)))
    columns = question_columns(headers, title_index, key_index, args.skip_columns_containing)
    groups, duplicates, blank_key_rows, blank_title_keys = group_rows(headers, rows, title_index, key_index, columns)

    mode = "DRY RUN - nothing will be saved" if args.dry_run else "IMPORT"
    print("%s: %d application(s), %d question column(s) from %s" % (mode, len(groups), len(columns), args.file))

    created, updated, not_found = [], [], []
    warnings = OrderedDict()
    errors = ["%s: row has no %s" % (key, args.title_column) for key in blank_title_keys]
    total = len(groups)
    for number, group in enumerate(groups.values(), 1):
        title, key = group["title"], group["key"]
        payload = {"templateName": title, "appId": key, "answers": group["answers"]}
        if args.completed_by:
            payload["completedBy"] = args.completed_by
        try:
            status, body = post_import(args.url, args.api_key, payload, args.dry_run, args.insecure)
        except StopRun as error:
            print("[%d/%d] %s STOPPED: %s" % (number, total, key, error))
            print("Stopping: fix the API key or its permissions and run again. Nothing after this row was sent.")
            return 1
        except (urllib.error.URLError, OSError, ValueError) as error:
            status, body = None, {"message": str(error)}
        prefix = "[%d/%d] %s" % (number, total, key)
        if status == 200:
            data = body.get("data") if isinstance(body.get("data"), dict) else {}
            action = data.get("action", "?")
            (created if action == "CREATED" else updated).append(key)
            if data.get("warnings"):
                warnings[key] = data["warnings"]
            print("%s %s -> %s (template %s)%s" % (
                prefix, data.get("applicationName", ""), action, data.get("templateAction", "?"),
                ", %d warning(s)" % len(data["warnings"]) if data.get("warnings") else ""))
        elif status == 404 and "App ID" in str(body.get("message", "")):
            not_found.append(key)
            print("%s skipped: application not found" % prefix)
        else:
            message = body.get("message") or body.get("error") or json.dumps(body)[:300]
            errors.append("%s: %s %s" % (key, status if status else "request failed", message))
            print("%s ERROR %s: %s" % (prefix, status, message))

    verb = "would be " if args.dry_run else ""
    print()
    print("Summary%s" % (" (dry run)" if args.dry_run else ""))
    print("  %screated: %d" % (verb, len(created)))
    print("  %supdated: %d" % (verb, len(updated)))
    print("  skipped (application not found): %d%s" % (len(not_found), ": " + ", ".join(not_found) if not_found else ""))
    print("  duplicate rows collapsed (last row wins): %d" % duplicates)
    if blank_key_rows:
        print("  rows without %s skipped: %d" % (args.key_column, blank_key_rows))
    print("  warnings: %d" % sum(len(w) for w in warnings.values()))
    for key, items in warnings.items():
        print("    %s:" % key)
        for item in items:
            print("      - %s" % item)
    print("  errors: %d" % len(errors))
    for error in errors:
        print("    - %s" % error)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
