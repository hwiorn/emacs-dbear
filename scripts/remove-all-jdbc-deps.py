#!/usr/bin/env python3
"""
Remove ALL JDBC driver dependencies from pom.xml files.
Following DBeaver's approach: drivers are defined in plugin.xml only
and downloaded at runtime, not at build time.

Keep only:
- dbear-plugin-api
- org.pf4j:pf4j
- org.slf4j:slf4j-api
"""

import re
from pathlib import Path

KEEP_DEPENDENCIES = {
    "org.dbear:dbear-plugin-api",
    "org.pf4j:pf4j",
    "org.slf4j:slf4j-api",
}


def clean_pom_xml(pom_path: Path):
    with open(pom_path, "r", encoding="utf-8") as f:
        content = f.read()

    original_content = content

    deps_match = re.search(r"<dependencies>(.*?)</dependencies>", content, re.DOTALL)
    if not deps_match:
        return False

    deps_section = deps_match.group(1)

    dep_pattern = r"<dependency>\s*<groupId>([^<]+)</groupId>\s*<artifactId>([^<]+)</artifactId>.*?</dependency>"

    removed = []

    def filter_dep(match):
        full_match = match.group(0)
        group = match.group(1)
        artifact = match.group(2)
        key = f"{group}:{artifact}"

        if key in KEEP_DEPENDENCIES:
            return full_match
        else:
            removed.append(key)
            return ""

    new_deps_section = re.sub(dep_pattern, filter_dep, deps_section, flags=re.DOTALL)

    new_deps_section = re.sub(r"\n\s*\n\s*\n", "\n\n", new_deps_section)

    new_content = (
        content[: deps_match.start(1)] + new_deps_section + content[deps_match.end(1) :]
    )

    if removed:
        for dep in removed:
            print(f"  Removed: {dep}")

        with open(pom_path, "w", encoding="utf-8") as f:
            f.write(new_content)
        return True

    return False


def main():
    plugins_dir = Path(__file__).parent.parent / "dbear-plugins"

    print("Removing ALL JDBC driver dependencies from pom.xml files...")
    print("(Following DBeaver: drivers defined in plugin.xml, downloaded at runtime)\n")
    print(f"Keeping only: {', '.join(KEEP_DEPENDENCIES)}\n")

    fixed_count = 0
    for plugin_dir in sorted(plugins_dir.iterdir()):
        if not plugin_dir.is_dir() or plugin_dir.name in (
            "target",
            ".mvn",
            "dbear-plugin-api",
        ):
            continue

        pom_path = plugin_dir / "pom.xml"
        if not pom_path.exists():
            continue

        plugin_name = plugin_dir.name
        print(f"Processing {plugin_name}...")

        if clean_pom_xml(pom_path):
            fixed_count += 1
            print(f"  ✓ Cleaned\n")
        else:
            print(f"  - No JDBC deps found\n")

    print(f"\nCleaned {fixed_count} plugins")


if __name__ == "__main__":
    main()
