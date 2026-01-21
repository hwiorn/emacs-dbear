#!/usr/bin/env python3
import os
import re
from pathlib import Path

PLUGINS_DIR = Path("dbear-plugins")

PF4J_DEPENDENCY = """        <dependency>
            <groupId>org.pf4j</groupId>
            <artifactId>pf4j</artifactId>
            <scope>provided</scope>
        </dependency>"""

SLF4J_DEPENDENCY = """        <dependency>
            <groupId>org.slf4j</groupId>
            <artifactId>slf4j-api</artifactId>
        </dependency>"""


def fix_pom_dependencies(pom_path: Path):
    with open(pom_path, "r") as f:
        content = f.read()

    modified = False

    if "org.pf4j" not in content:
        content = re.sub(r"(<dependencies>)", r"\1\n" + PF4J_DEPENDENCY, content)
        modified = True

    if "slf4j-api" not in content:
        content = re.sub(r"(</dependencies>)", SLF4J_DEPENDENCY + r"\n    \1", content)
        modified = True

    if modified:
        with open(pom_path, "w") as f:
            f.write(content)
        return True
    return False


def main():
    print("Fixing POM dependencies...")

    fixed_count = 0
    for plugin_dir in sorted(PLUGINS_DIR.glob("dbear-plugin-*")):
        if plugin_dir.name == "dbear-plugin-api":
            continue

        pom_path = plugin_dir / "pom.xml"
        if not pom_path.exists():
            continue

        if fix_pom_dependencies(pom_path):
            print(f"  Fixed: {plugin_dir.name}")
            fixed_count += 1

    print(f"\nFixed {fixed_count} plugins")


if __name__ == "__main__":
    main()
