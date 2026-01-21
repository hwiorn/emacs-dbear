#!/usr/bin/env python3

import re
from pathlib import Path

UNAVAILABLE_ARTIFACTS = {
    "cubrid:cubrid-jdbc",
    "com.intersystems:intersystems-jdbc",
    "io.snappydata:gemfirexd-client",
    "com.openlinksw:virtjdbc4_3",
    "com.taosdata.jdbc:taos-jdbcdriver",
    "monetdb:monetdb-jdbc",
    "com.omnisci:omnisci-jdbc",
    "org.apache.kylin:kylin-jdbc",
    "com.salesforce.datacloud:jdbc",
    "org.teiid:teiid",
    "jdk.tools:jdk.tools",
}


def make_optional(pom_path: Path):
    with open(pom_path, "r", encoding="utf-8") as f:
        content = f.read()

    original_content = content

    pattern = r"(<dependency>\s*<groupId>([^<]+)</groupId>\s*<artifactId>([^<]+)</artifactId>\s*<version>[^<]+</version>)(\s*</dependency>)"

    def replace_dep(match):
        full_dep = match.group(0)
        group = match.group(2)
        artifact = match.group(3)
        key = f"{group}:{artifact}"

        if key in UNAVAILABLE_ARTIFACTS and "<optional>" not in full_dep:
            print(f"  Making optional: {key}")
            return (
                match.group(1)
                + "\n            <optional>true</optional>"
                + match.group(4)
            )
        return full_dep

    content = re.sub(pattern, replace_dep, content, flags=re.MULTILINE | re.DOTALL)

    if content != original_content:
        with open(pom_path, "w", encoding="utf-8") as f:
            f.write(content)
        return True
    return False


def main():
    plugins_dir = Path(__file__).parent.parent / "dbear-plugins"

    print("Making unavailable dependencies optional...\n")

    fixed_count = 0
    for plugin_dir in sorted(plugins_dir.iterdir()):
        if not plugin_dir.is_dir() or plugin_dir.name == "target":
            continue

        pom_path = plugin_dir / "pom.xml"
        if not pom_path.exists():
            continue

        plugin_name = plugin_dir.name
        print(f"Checking {plugin_name}...")

        if make_optional(pom_path):
            fixed_count += 1
            print(f"  ✓ Fixed\n")
        else:
            print(f"  - No changes\n")

    print(f"\nFixed {fixed_count} plugins")


if __name__ == "__main__":
    main()
