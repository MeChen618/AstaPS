#!/usr/bin/env python3
"""Count quest types against registered handlers; registration is not an end-to-end test."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
from zipfile import BadZipFile


def audit(table, source, resources=None, steps=()):
    raw = table.read_bytes()
    rows = json.loads(raw)
    result = {"quest_rows": len(rows), "table_sha256": hashlib.sha256(raw).hexdigest()}
    all_registered = set()
    for kind, slots, annotation, prefix, folder in (
        ("conditions", ("finishCond", "failCond"), "QuestValueContent", "QUEST_CONTENT_", "content"),
        ("execs", ("beginExec", "finishExec", "failExec"), "QuestValueExec", "QUEST_EXEC_", "exec"),
    ):
        counts = Counter()
        for row in rows:
            for slot in slots:
                for entry in row.get(slot, []):
                    name = entry.get("type", entry.get("_type"))
                    if name:
                        counts[name] += 1
        registered = set()
        for path in (source / "src/main/java/emu/grasscutter/game/quest" / folder).glob("*.java"):
            for block in re.findall(r"@" + annotation + r"\s*\((.*?)\)", path.read_text(encoding="utf-8"), re.S):
                registered.update(re.findall(prefix + r"[A-Z0-9_]+", block))
        all_registered.update(registered)
        missing = {name: count for name, count in counts.most_common() if name not in registered}
        result[kind] = {
            "total": sum(counts.values()),
            "with_registered_handler": sum(count for name, count in counts.items() if name in registered),
            "without_registered_handler": sum(missing.values()),
            "missing_types": missing,
        }
    result["limitation"] = "A registered handler may still lack an event source, state persistence, or client validation."
    if resources:
        from quest_trace import supports_group_lists, trace

        result["trace"] = trace(rows, resources, all_registered, steps,
                                group_lists=supports_group_lists(source))
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("quest_table", type=Path)
    parser.add_argument("--source-root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--trace-resources", type=Path, help="Extracted resource root or ZIP")
    selection = parser.add_mutually_exclusive_group()
    selection.add_argument("--all-steps", action="store_true", help="Include details for the whole table")
    selection.add_argument("--step", action="append", type=int, default=[], help="Subquest ID to explain")
    parser.add_argument("--compare", type=Path, help="Earlier JSON report with a trace")
    parser.add_argument("--fail-on-loss", action="store_true", help="Exit 1 for newly lost evidence")
    args = parser.parse_args()
    if (args.step or args.all_steps or args.compare) and not args.trace_resources:
        parser.error("--step and --compare require --trace-resources")
    if args.fail_on_loss and not args.compare:
        parser.error("--fail-on-loss requires --compare")
    try:
        report = audit(args.quest_table, args.source_root, args.trace_resources, None if args.all_steps else args.step)
        if args.compare:
            from quest_trace import compare

            before = json.loads(args.compare.read_bytes())
            report["comparison"] = compare(before["trace"], report["trace"])
    except (ValueError, KeyError, OSError, BadZipFile) as error:
        parser.error(str(error))
    print(json.dumps(report, indent=None if args.trace_resources else 2, ensure_ascii=bool(args.trace_resources)))
    if args.fail_on_loss and report["comparison"]["lost"]:
        raise SystemExit(1)
