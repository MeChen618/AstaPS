"""Static quest diagnostics. Never import Lua, boot a server or modify a pack."""
from collections import Counter, defaultdict
from contextlib import contextmanager
import hashlib
import json
import re
from zipfile import ZipFile

GROUP = re.compile(r"Scripts/Scene/(\d+)/scene\1_group(\d+)\.lua$")
BIN = re.compile(r"BinOutput/Quest/(\d+)\.json$")
PHASES = {"beginExec": "START", "finishExec": "FINISH", "failExec": "FINISH"}
NOTIFY = "QUEST_EXEC_NOTIFY_GROUP_LUA"
LUA = "QUEST_CONTENT_LUA_NOTIFY"
STATE = "QUEST_COND_STATE_EQUAL"


def field(row, key, default=None):
    return row.get(key, row.get("_" + key, default))


def entries(row, slot):
    return [a for a in row.get(slot) or [] if a and field(a, "type")]


@contextmanager
def resource_files(path):
    """Yield a stream of relevant files, without extracting archive entries."""
    if path.is_dir():
        def files():
            for folder, pattern in (("Scripts/Scene", "*/*.lua"), ("BinOutput/Quest", "*.json")):
                for item in sorted((path / folder).glob(pattern)):
                    name = item.relative_to(path).as_posix()
                    if GROUP.fullmatch(name) or BIN.fullmatch(name):
                        yield name, item.read_bytes()
        yield files()
    else:
        with ZipFile(path) as archive:
            marker = "ExcelBinOutput/QuestExcelConfigData.json"
            roots = [n[:-len(marker)] for n in archive.namelist()
                     if n == marker or n.endswith("/" + marker)]
            if len(roots) != 1:
                raise ValueError("Expected exactly one resource root in the ZIP")
            prefix = roots[0]
            names = sorted(n for n in archive.namelist() if n.startswith(prefix))
            if len(set(names)) != len(names):
                raise ValueError("Duplicate ZIP members")
            yield ((n[len(prefix):], archive.read(n)) for n in names
                   if GROUP.fullmatch(n[len(prefix):]) or BIN.fullmatch(n[len(prefix):]))


# Restrict inference to literal calls and the exported flat trigger table format.
# Strip comments without treating '--' inside quoted progress keys as a comment.
LEXEME = re.compile(r"""--\[(=*)\[.*?\]\1\]|--[^\n]*|\[(=*)\[.*?\]\2\]|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""", re.S)
TRIGGER = re.compile(r"\{([^{}]*?\bevent\s*=\s*EventType\.EVENT_([A-Z0-9_]+)\b[^{}]*)\}")
FUNCTION = re.compile(r"(?m)^[ \t]*(?:local\s+)?function\s+(\w+)\s*\(")
PROGRESS = re.compile(r"""\bScriptLib\s*\.\s*AddQuestProgress\s*\(\s*\w+\s*,\s*(['"])([^'"\\\r\n]+)\1\s*\)""")
PROPERTIES = re.compile(r"""\b(name|action|source)\s*=\s*(['"])([^'"\\]*)\2(?=\s*(?:[,;]|$))""")


def suites(code, strings):
    """Read only literal, sequential suites with a fixed initial index."""
    init = re.search(r"(?m)^\s*init_config\s*=\s*\{([^{}]*)\}", code)
    start = re.search(r"(?m)^\s*suites\s*=\s*\{", code)
    if not init or not start or re.search(r"\brand_suite\s*=\s*true", init[1]):
        return None
    index = re.search(r"\bsuite\s*=\s*(\d+)\s*(?:,|$)", init[1])
    if not index:
        return None
    depth, count, active = 1, 0, defaultdict(list)
    for pos in range(start.end(), len(code)):
        char = code[pos]
        if char == "{":
            if depth == 1:
                begin = pos
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return (int(index[1]), active) if 0 < int(index[1]) <= count else None
            if depth == 1:
                count += 1
                names = re.search(r"\btriggers\s*=\s*\{([^{}]*)\}", code[begin:pos])
                if not names or re.sub(r'"\d+"|[,\s]', "", names[1]):
                    return None
                for token in re.findall(r'"\d+"', names[1]):
                    active[strings[token]].append(count)
        elif depth == 1 and char not in ", \t\r\n":
            return None
    return None


def lua_index(text, scene, group, listeners, emitters):
    if "AddQuestProgress" not in text and "EVENT_QUEST_" not in text and "EVENT_CUTSCENE_END" not in text:
        return
    strings = {}

    def mask(match):
        token = match[0]
        if token[0] in ("'", '"'):
            ident = f'"{len(strings)}"'
            strings[ident] = token[1:-1]
            return ident
        return " " + "\n" * token.count("\n")

    code = LEXEME.sub(mask, text)
    actions = defaultdict(list)
    action_names = defaultdict(set)
    schedule = suites(code, strings) if "AddQuestProgress" in code else None
    for trigger in TRIGGER.finditer(code):
        fields = {k: strings['"' + value + '"'] for k, _, value in PROPERTIES.findall(trigger[1])}
        # An expression is not a wildcard. Do not guess its value.
        if "source" not in fields and re.search(r"\bsource\s*=", trigger[1]):
            continue
        source = fields.get("source", "")
        event = trigger[2]
        if event in ("QUEST_START", "QUEST_FINISH") and "source" in fields:
            listeners[scene, group, event[6:]].add(source)
        if fields.get("action"):
            actions[fields["action"]].append((event, source))
            if fields.get("name"):
                action_names[fields["action"]].add(fields["name"])

    functions = iter(FUNCTION.finditer(code))
    upcoming = next(functions, None)
    current = None
    for call in PROGRESS.finditer(code):
        while upcoming and upcoming.start() < call.start():
            current, upcoming = upcoming, next(functions, None)
        key = strings['"' + call[2] + '"']
        if not key:
            continue
        item = {"scene": scene, "group": group, "line": code.count("\n", 0, call.start()) + 1}
        if current and not re.search(r"(?m)^end\b", code[current.end():call.start()]):
            item["function"] = current[1]
            item["listeners"] = sorted(actions[current[1]])
            if schedule and action_names[current[1]]:
                initial, active = schedule
                item["initial_suite"] = initial
                item["trigger_suites"] = sorted({n for name in action_names[current[1]]
                                                 for n in active[name]})
        emitters[key].append(item)


def load_resources(path):
    groups, bins = set(), {}
    listeners, emitters = defaultdict(set), defaultdict(list)
    digest = hashlib.sha256()
    with resource_files(path) as files:
        for name, raw in files:
            digest.update(name.encode() + b"\0" + hashlib.sha256(raw).digest())
            m = GROUP.fullmatch(name)
            if m:
                scene, group = map(int, m.groups())
                groups.add((scene, group))
                lua_index(raw.decode("utf-8-sig", errors="replace"), scene, group, listeners, emitters)
            else:
                main = int(BIN.fullmatch(name)[1])
                for row in json.loads(raw).get("subQuests") or []:
                    if row.get("subId"):
                        bins[main, row["subId"]] = row
    if not groups:
        raise ValueError("No Scripts/Scene/<scene>/scene<scene>_group<id>.lua files found")
    for items in emitters.values():
        items.sort(key=lambda item: (item["scene"], item["group"], item["line"]))
    return groups, bins, listeners, emitters, digest.hexdigest()


def dependencies(row, native):
    """Only positive, mandatory finished-state edges. ORs are not chains."""
    conditions = entries(row, "acceptCond")
    logic = row.get("acceptCondComb")
    if row["mainId"] in (351, 363):
        conditions = [a for a in entries(native, "acceptCond") if field(a, "param")] or conditions
        logic = native.get("acceptCondComb") or logic
    if len(conditions) > 1 and logic != "LOGIC_AND":
        return []
    if logic not in (None, "LOGIC_AND", "LOGIC_OR", "LOGIC_NONE"):
        return []
    result = set()
    for cond in conditions:
        params = field(cond, "param") or []
        if field(cond, "type") == STATE and len(params) >= 2 and params[1] == 3 and params[0] > 0:
            result.add(params[0])
    return sorted(result)


def supports_group_lists(source):
    """Conservatively recognize the executor that delegates to the list parser."""
    path = source / "src/main/java/emu/grasscutter/game/quest/exec/ExecNotifyGroupLua.java"
    if not path.is_file():
        return False
    code = re.sub(r"//[^\n]*|/\*.*?\*/", "", path.read_text(encoding="utf-8"), flags=re.S)
    return bool(re.search(r"\bExecRegisterDynamicGroupOnly\s*\.\s*parseGroupIds\s*\(", code))


def targets(params, group_lists=False):
    if len(params) < 2:
        return None
    groups = str(params[1])
    parts = [p.strip() for p in groups.split(",")] if group_lists else [groups]
    values = [str(params[0]), *parts]
    if not all(re.fullmatch(r"\+?[0-9]{1,10}", p) and 0 < int(p) <= 2147483647 for p in values):
        return None
    return int(values[0]), list(dict.fromkeys(map(int, values[1:])))


def cycles(graph):
    """Return the nontrivial strongly connected components without recursion limits."""
    reverse = defaultdict(list)
    visited, order = set(), []
    for node, neighbors in graph.items():
        for other in neighbors:
            reverse[other].append(node)
        stack = [(node, False)]
        while stack:
            current, done = stack.pop()
            if done:
                order.append(current)
            elif current not in visited and current in graph:
                visited.add(current)
                stack.append((current, True))
                stack.extend((dep, False) for dep in graph[current])
    for node in reversed(order):
        if node not in visited:
            continue
        stack, component = [node], []
        while stack:
            current = stack.pop()
            if current in visited:
                visited.remove(current)
                component.append(current)
                stack.extend(reverse[current])
        if len(component) > 1 or node in graph[node]:
            yield sorted(component)


def trace(rows, path, registered, selected=(), *, group_lists=False):
    groups, bins, listeners, emitters, digest = load_resources(path)
    by_id = {row["subId"]: row for row in rows}
    if len(by_id) != len(rows):
        raise ValueError("Duplicate subId in quest table")
    selected = by_id.keys() if selected is None else set(selected)
    absent = sorted(set(selected) - by_id.keys())
    if absent:
        raise ValueError(f"Unknown subquests: {absent}")

    graph, details, findings = {}, {}, set()
    successors = defaultdict(list)
    stats = Counter()
    dispatched = set()
    # Store successful checks too. A comparison can then separate a lost link
    # from an entirely new objective, or a row removed by a different export.
    checked = set()

    def check(step, code, subject, gap):
        key = (step, code, subject)
        checked.add(key)
        if gap:
            findings.add(key)

    for step, row in sorted(by_id.items()):
        native = bins.get((row["mainId"], step), {})
        graph[step] = dependencies(row, native)
        placeholder = any(field(c, "type") == STATE and (field(c, "param") or [])[:2] == [0, 3]
                          for c in entries(row, "acceptCond"))
        stats["rows_with_table_state_zero"] += placeholder
        for dep in graph[step]:
            successors[dep].append(step)
            check(step, "missing_predecessor", str(dep), dep not in by_id)
        events = []
        signals = []
        for slot, phase in PHASES.items():
            actions = entries(row, slot)
            origin = "table" if actions else "bin"
            for action in actions or entries(native, slot):
                kind = field(action, "type")
                check(step, "unregistered_action", f"{slot}/{kind}", kind not in registered)
                if kind != NOTIFY:
                    continue
                parsed = targets(field(action, "param") or [], group_lists)
                check(step, "invalid_notification", slot, not parsed)
                if not parsed:
                    continue
                scene, ids = parsed
                stats["notification_actions"] += 1
                stats["multi_group_actions"] += len(ids) > 1
                for group in ids:
                    dispatched.add((step, phase, scene, group))
                    subject = f"{slot}/{scene}/{group}"
                    exists = (scene, group) in groups
                    check(step, "group_file_not_seen", subject, not exists)
                    sources = listeners.get((scene, group, phase), set())
                    matched = str(step) in sources or "" in sources
                    if exists:
                        check(step, "listener_not_seen", subject, not matched)
                    stats["notification_targets"] += 1
                    if step in selected:
                        events.append(dict(slot=slot, origin=origin, scene=scene, group=group,
                                           event="QUEST_" + phase, file=exists, sources=sorted(sources)))

        for cond in entries(row, "finishCond"):
            kind = field(cond, "type")
            check(step, "unregistered_finish", kind, kind not in registered)
            if kind != LUA:
                continue
            key = field(cond, "param_str") or ""
            producers = emitters.get(key, [])
            check(step, "literal_emitter_not_seen", key, not producers)
            if producers and all("trigger_suites" in p for p in producers):
                # A different suite can be selected by other scripts. This is a prompt
                # to check activation, not permission to force the suite on arrival.
                check(step, "check_suite_activation", key,
                      not any(p["initial_suite"] in p["trigger_suites"] for p in producers))
            stats["lua_objectives"] += 1
            stats["with_literal_emitter"] += bool(producers)
            if step in selected:
                signals.append(dict(key=key, count=field(cond, "count") or 1, emitters=producers))

        if step in selected:
            details[step] = dict(main=row["mainId"], order=row.get("order"), requires=graph[step],
                                 table_state_zero=placeholder,
                                 chapter_finish_rows=len(entries(native, "finishCond")),
                                 notifications=events, progress=signals)

    for step, row in by_id.items():
        native = bins.get((row["mainId"], step), {})
        hidden = (native.get("showType") or row.get("showType")) == "QUEST_HIDDEN"
        if hidden and successors.get(step):
            check(step, "hidden_empty_gate", "finishCond",
                  not entries(row, "finishCond")
                  and not native.get("finishParent", row.get("finishParent")))
    # Cross-check both directions. Removing a notify action must remain visible
    # even though there is no longer an outgoing edge to inspect on the row.
    for (scene, group, phase), sources in listeners.items():
        for source in sources:
            if not re.fullmatch("[1-9][0-9]{0,9}", source):
                continue
            step = int(source)
            if step not in by_id:
                stats["listeners_outside_table"] += 1
                continue
            missing = (step, phase, scene, group) not in dispatched
            check(step, "notification_not_seen", f"{phase}/{scene}/{group}", missing)
            if step in selected:
                details[step].setdefault("listens", []).append(
                    dict(scene=scene, group=group, phase=phase, notified=not missing))
    components = list(cycles(graph))
    cyclic = {step for component in components for step in component}
    for step in graph:
        check(step, "mandatory_cycle", "acceptCond", step in cyclic)

    flagged = {s for s, _, _ in findings}
    for step, detail in details.items():
        detail["required_by"] = successors[step]
        if "listens" in detail:
            detail["listens"].sort(key=lambda x: (x["phase"], x["scene"], x["group"]))
        seen, stack = {step}, list(graph[step])
        while stack:
            dep = stack.pop()
            if dep not in seen:
                seen.add(dep)
                stack.extend(graph.get(dep, []))
        detail["flagged_predecessors"] = sorted((seen - {step}) & flagged)

    def rank(step):
        return by_id[step].get("order", 0), step

    earliest = {}
    for step in sorted(flagged, key=rank):
        earliest.setdefault(by_id[step]["mainId"], step)
    return {
        "schema": 1,
        "group_list_support": group_lists,
        "resource_sha256": digest,
        "stats": dict(stats, group_files=len(groups), bin_steps=len(bins),
                      flagged_steps=len(flagged), flagged_parents=len(earliest)),
        "counts": dict(sorted(Counter(code for _, code, _ in findings).items())),
        "first_by_order": dict(sorted(earliest.items())),
        "cycles": sorted(components),
        "steps": details,
        "findings": sorted(findings),
        "observed": sorted(checked - findings),
        "limitation": (
            "Review candidates only. The state-zero marker is informational. Only mandatory edges "
            "and literal scene Lua patterns are indexed. Runtime registration, computed keys, "
            "alternative paths, condition truth, saves and client behavior are not verified."
        ),
    }


def compare(before, after):
    if before.get("schema") != after["schema"]:
        raise ValueError("Incompatible trace schema")
    old, new = set(map(tuple, before["findings"])), set(map(tuple, after["findings"]))
    lost = (new - old) & set(map(tuple, before["observed"]))
    restored = (old - new) & set(map(tuple, after["observed"]))
    return {
        "lost": sorted(lost),
        "restored": sorted(restored),
        "new_unverified": sorted(new - old - lost),
        "no_longer_checked": sorted(old - new - restored),
    }
