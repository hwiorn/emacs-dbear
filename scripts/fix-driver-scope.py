#!/usr/bin/env python3
"""
Change JDBC driver dependencies from optional to provided scope.
This allows plugins to compile without the driver being available in Maven Central.
The driver will be downloaded at runtime instead.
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


def fix_pom_xml(pom_path: Path):
    with open(pom_path, "r", encoding="utf-8") as f:
        content = f.read()

    original_content = content

    for artifact in UNAVAILABLE_ARTIFACTS:
        group, art = artifact.split(":")

        pattern = rf"(<dependency>\s*<groupId>{re.escape(group)}</groupId>\s*<artifactId>{re.escape(art)}</artifactId>\s*<version>[^<]+</version>)(\s*<optional>true</optional>)?(\s*</dependency>)"

        def replace_dep(match):
            dep_start = match.group(1)
            dep_end = match.group(3)

            if "<scope>provided</scope>" in match.group(0):
                return match.group(0)

            print(f"  {artifact}: optional -> provided")
            return dep_start + "\n            <scope>provided</scope>" + dep_end

        content = re.sub(pattern, replace_dep, content, flags=re.MULTILINE | re.DOTALL)

    if content != original_content:
        with open(pom_path, "w", encoding="utf-8") as f:
            f.write(content)
        return True
    return False


def main():
    plugins_dir = Path(__file__).parent.parent / "dbear-plugins"

    print("Changing unavailable driver dependencies to provided scope...\n")

    fixed_count = 0
    for plugin_dir in sorted(plugins_dir.iterdir()):
        if not plugin_dir.is_dir() or plugin_dir.name in ("target", ".mvn"):
            continue

        pom_path = plugin_dir / "pom.xml"
        if not pom_path.exists():
            continue

        plugin_name = plugin_dir.name
        print(f"Checking {plugin_name}...")

        if fix_pom_xml(pom_path):
            fixed_count += 1
            print(f"  ✓ Fixed\n")
        else:
            print(f"  - No changes\n")

    print(f"\nFixed {fixed_count} plugins")


if __name__ == "__main__":
    main()
