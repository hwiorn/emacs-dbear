#!/usr/bin/env python3
"""
Remove unavailable JDBC driver dependencies from pom.xml.
These drivers are defined in plugin.xml and downloaded at runtime.
"""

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
    "nl.topicus:spanner-jdbc",
    "com.sap.cloud.db.jdbc:ngdbc",
}


def remove_deps_from_pom(pom_path: Path):
    with open(pom_path, "r", encoding="utf-8") as f:
        content = f.read()

    original_content = content

    for artifact in UNAVAILABLE_ARTIFACTS:
        group, art = artifact.split(":")

        pattern = rf"\s*<dependency>\s*<groupId>{re.escape(group)}</groupId>\s*<artifactId>{re.escape(art)}</artifactId>.*?</dependency>"

        if re.search(pattern, content, flags=re.DOTALL):
            print(f"  Removing: {artifact}")
            content = re.sub(pattern, "", content, flags=re.DOTALL)

    if content != original_content:
        with open(pom_path, "w", encoding="utf-8") as f:
            f.write(content)
        return True
    return False


def main():
    plugins_dir = Path(__file__).parent.parent / "dbear-plugins"

    print("Removing unavailable JDBC driver dependencies from pom.xml...\n")
    print("(These drivers are defined in plugin.xml and downloaded at runtime)\n")

    fixed_count = 0
    for plugin_dir in sorted(plugins_dir.iterdir()):
        if not plugin_dir.is_dir() or plugin_dir.name in ("target", ".mvn"):
            continue

        pom_path = plugin_dir / "pom.xml"
        if not pom_path.exists():
            continue

        plugin_name = plugin_dir.name
        print(f"Checking {plugin_name}...")

        if remove_deps_from_pom(pom_path):
            fixed_count += 1
            print(f"  ✓ Fixed\n")
        else:
            print(f"  - No changes\n")

    print(f"\nFixed {fixed_count} plugins")


if __name__ == "__main__":
    main()
