#!/usr/bin/env python3
"""Pure-local dependency upgrader for Gradle builds.

Queries Maven Central for the latest STABLE version of every dependency
declared in build.gradle / gradle/*.gradle, the Gradle Plugin Portal for
every versioned 'plugins { id "..." version "..." }' declaration, and Maven
Central for embedded formatter/tool versions such as
googleJavaFormat('...'), then rewrites those versions in place. Never
contacts GitHub, never opens PRs, never writes pre-release versions, and
leaves anything whose metadata cannot be fetched exactly as-is.

Usage:
    python3 tools/dependency-upgrade.py           # check + apply
    python3 tools/dependency-upgrade.py --check   # report only, no writes
"""

import re
import ssl
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from functools import cmp_to_key
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FILES = [ROOT / 'build.gradle'] + sorted((ROOT / 'gradle').glob('*.gradle'))

QUALIFIER = re.compile(
    r'(?i)(alpha|beta|rc(?![a-z])|snapshot|milestone|preview|incubating|cr\d|-?m\d+$|\d*ea\d*|b\d+$)')

# Artifacts that must NOT be bumped independently because their modules have
# to move as one set (or require manual migration).
SKIP = {
    'org.jline:jline-reader': 'jline modules upgrade as one set',
    'org.jline:jline-console': 'jline modules upgrade as one set',
    'org.jline:jline-terminal-jni': 'jline modules upgrade as one set',
}

COORD = re.compile(r"'([A-Za-z0-9._-]+):([A-Za-z0-9._-]+):([A-Za-z0-9._-]+)'")

# Gradle plugins DSL: id 'com.example.plugin' version '1.2.3' (quotes optional).
PLUGIN = re.compile(
    r"""\bid\s*\(?\s*(?P<idq>['"])(?P<id>[A-Za-z0-9._-]+)(?P=idq)\s*\)?\s*"""
    r"""version\s*\(?\s*(?P<verq>['"])(?P<version>[^'"]+)(?P=verq)""")

# Formatter/tool versions embedded in build scripts, mapped to Maven Central.
TOOLS = {
    'googleJavaFormat': ('com.google.googlejavaformat', 'google-java-format'),
}
TOOL_PATTERNS = {
    name: re.compile(rf"""\b{name}\s*\(\s*(?P<q>['"])(?P<version>[^'"]+)(?P=q)\s*\)""")
    for name in TOOLS
}


def is_stable(v):
    v2 = re.sub(r'(?i)\.?final$', '', v)
    return not QUALIFIER.search(v2)


def key(v):
    v2 = re.sub(r'(?i)\.?final$', '', v)
    out = []
    for p in re.split(r'[._-]', v2):
        if p.isdigit():
            out.append((0, int(p)))
        else:
            m = re.match(r'(\d+)(.*)', p)
            if m:
                out.append((0, int(m.group(1))))
                if m.group(2):
                    out.append((1, m.group(2)))
            else:
                out.append((1, p))
    return out


def cmpv(a, b):
    ka, kb = key(a), key(b)
    for x, y in zip(ka, kb):
        if x != y:
            return -1 if x < y else 1
    return (len(ka) > len(kb)) - (len(ka) < len(kb))


def latest_stable_from(url):
    xml = urllib.request.urlopen(url, timeout=30, context=ssl.create_default_context()).read().decode()
    stable = [v for v in re.findall(r'<version>([^<]+)</version>', xml) if is_stable(v)]
    if not stable:
        return None
    return max(stable, key=cmp_to_key(cmpv))


def latest_stable(g, a):
    return latest_stable_from(
        f'https://repo1.maven.org/maven2/{g.replace(".", "/")}/{a}/maven-metadata.xml')


def latest_plugin_stable(pid):
    path = pid.replace('.', '/')
    return latest_stable_from(
        f'https://plugins.gradle.org/m2/{path}/{pid}.gradle.plugin/maven-metadata.xml')


def replace_plugin_version(text, pid, old, new):
    def repl(m):
        if m.group('id') != pid or m.group('version') != old:
            return m.group(0)
        start = m.start('version') - m.start(0)
        end = m.end('version') - m.start(0)
        return m.group(0)[:start] + new + m.group(0)[end:]

    return PLUGIN.sub(repl, text)


def replace_tool_version(text, name, old, new):
    def repl(m):
        if m.group('version') != old:
            return m.group(0)
        start = m.start('version') - m.start(0)
        end = m.end('version') - m.start(0)
        return m.group(0)[:start] + new + m.group(0)[end:]

    return TOOL_PATTERNS[name].sub(repl, text)


def main():
    check_only = '--check' in sys.argv
    texts = {f: f.read_text() for f in FILES if f.is_file()}

    coords, seen = [], set()
    for t in texts.values():
        for m in COORD.finditer(t):
            g, a, v = m.group(1), m.group(2), m.group(3)
            if (g, a) not in seen:
                seen.add((g, a))
                coords.append((g, a, v))

    plugins, plugin_seen = [], set()
    for t in texts.values():
        for m in PLUGIN.finditer(t):
            pid, v = m.group('id'), m.group('version')
            if pid not in plugin_seen:
                plugin_seen.add(pid)
                plugins.append((pid, v))

    tools, tool_seen = [], set()
    for t in texts.values():
        for name, pattern in TOOL_PATTERNS.items():
            for m in pattern.finditer(t):
                token = (name, m.group('version'))
                if token not in tool_seen:
                    tool_seen.add(token)
                    tools.append(token)

    with ThreadPoolExecutor(max_workers=10) as pool:
        futures = {(c[0], c[1]): pool.submit(latest_stable, c[0], c[1]) for c in coords}
        plugin_futures = {p: pool.submit(latest_plugin_stable, p) for p, _ in plugins}
        tool_futures = {
            coord: pool.submit(latest_stable, coord[0], coord[1])
            for coord in {TOOLS[name] for name, _ in tools}
        }

        changes, skipped = [], []
        for g, a, cur in coords:
            try:
                best = futures[(g, a)].result()
            except Exception as e:
                print(f'FETCH_FAIL  {g}:{a}  (keeping {cur}: {type(e).__name__}: {e})')
                continue
            if best is None:
                print(f'NO_STABLE   {g}:{a}  (keeping {cur})')
                continue
            if cmpv(best, cur) <= 0:
                continue  # already latest
            if g + ':' + a in SKIP:
                skipped.append((g, a, cur, best))
                print(f'SKIPPED     {g}:{a}  {cur} -> {best}  ({SKIP[g + ":" + a]})')
                continue
            changes.append((g, a, cur, best))
            print(f'UPGRADE     {g}:{a}  {cur} -> {best}')

        plugin_changes = []
        for pid, cur in plugins:
            try:
                best = plugin_futures[pid].result()
            except Exception as e:
                print(f'FETCH_FAIL  plugin {pid}  (keeping {cur}: {type(e).__name__}: {e})')
                continue
            if best is None:
                print(f'NO_STABLE   plugin {pid}  (keeping {cur})')
                continue
            if cmpv(best, cur) <= 0:
                continue  # already latest
            plugin_changes.append((pid, cur, best))
            print(f'UPGRADE     plugin {pid}  {cur} -> {best}')

        tool_changes = []
        for name, cur in tools:
            g, a = TOOLS[name]
            try:
                best = tool_futures[(g, a)].result()
            except Exception as e:
                print(f'FETCH_FAIL  {name}  (keeping {cur}: {type(e).__name__}: {e})')
                continue
            if best is None:
                print(f'NO_STABLE   {name}  (keeping {cur})')
                continue
            if cmpv(best, cur) <= 0:
                continue  # already latest
            tool_changes.append((name, cur, best))
            print(f'UPGRADE     {name}  {cur} -> {best}')

    if not changes and not plugin_changes and not tool_changes:
        print('\nAll dependencies, plugins and tools are at the latest stable version.')
    elif check_only:
        total = len(changes) + len(plugin_changes) + len(tool_changes)
        print(f'\n{total} upgrade(s) available — run without --check to apply.')
    else:
        n_total = 0
        for f, t in texts.items():
            n_file = 0
            for g, a, old, new in changes:
                token_old, token_new = f'{g}:{a}:{old}', f'{g}:{a}:{new}'
                n = t.count(token_old)
                if n:
                    t = t.replace(token_old, token_new)
                    n_file += n
            for pid, old, new in plugin_changes:
                n = sum(1 for m in PLUGIN.finditer(t)
                        if m.group('id') == pid and m.group('version') == old)
                if n:
                    t = replace_plugin_version(t, pid, old, new)
                    n_file += n
            for name, old, new in tool_changes:
                n = sum(1 for m in TOOL_PATTERNS[name].finditer(t)
                        if m.group('version') == old)
                if n:
                    t = replace_tool_version(t, name, old, new)
                    n_file += n
            if n_file:
                f.write_text(t)
                n_total += n_file
                print(f'WROTE       {f.relative_to(ROOT)}  ({n_file} replacement(s))')
        print(f'\nApplied {n_total} replacement(s) across build scripts.'
              ' Run the build to re-validate resolution.')
    if skipped:
        print(f'{len(skipped)} artifact(s) skipped — see SKIPPED lines above.')
    return 0


if __name__ == '__main__':
    sys.exit(main())
