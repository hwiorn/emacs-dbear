#!/usr/bin/env python3
"""
Consolidate 80+ individual DBear plugins into ~15-20 consolidated plugins.

This script:
1. Reads generated plugin.xml files from dbear-plugins/generated/
2. Identifies which existing plugins should be merged
3. Creates new consolidated plugin directories
4. Merges Java code from existing plugins
5. Copies generated plugin.xml to each consolidated plugin
6. Updates pom.xml files with correct dependencies

Usage:
    python3 scripts/consolidate-plugins.py [--dry-run]
"""

import os
import re
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path
from dataclasses import dataclass, field
from typing import Optional
import argparse

DBEAR_PLUGINS_DIR = Path("dbear-plugins")
GENERATED_DIR = DBEAR_PLUGINS_DIR / "generated"
CONSOLIDATED_DIR = DBEAR_PLUGINS_DIR / "consolidated"


@dataclass
class MavenDependency:
    group_id: str
    artifact_id: str
    version: str

    def to_xml(self) -> str:
        return f"""        <dependency>
            <groupId>{self.group_id}</groupId>
            <artifactId>{self.artifact_id}</artifactId>
            <version>{self.version}</version>
        </dependency>"""


@dataclass
class DriverInfo:
    id: str
    name: str
    driver_class: str
    maven_deps: list[MavenDependency] = field(default_factory=list)


@dataclass
class PluginInfo:
    plugin_id: str
    name: str
    description: str
    drivers: list[DriverInfo] = field(default_factory=list)
    all_maven_deps: list[MavenDependency] = field(default_factory=list)


def parse_generated_plugin_xml(xml_path: Path) -> Optional[PluginInfo]:
    """Parse a generated plugin.xml file."""
    try:
        tree = ET.parse(xml_path)
        root = tree.getroot()
    except ET.ParseError as e:
        print(f"  Error parsing {xml_path}: {e}")
        return None

    plugin_id = root.get("id", "")
    name = root.find("name")
    description = root.find("description")

    plugin = PluginInfo(
        plugin_id=plugin_id,
        name=name.text if name is not None else plugin_id,
        description=description.text if description is not None else "",
    )

    drivers_elem = root.find("drivers")
    if drivers_elem is not None:
        for driver_elem in drivers_elem.findall("driver"):
            driver = DriverInfo(
                id=driver_elem.get("id", ""),
                name=driver_elem.get("name", ""),
                driver_class=driver_elem.get("class", ""),
            )

            for maven_elem in driver_elem.findall("maven"):
                dep = MavenDependency(
                    group_id=maven_elem.get("group", ""),
                    artifact_id=maven_elem.get("artifact", ""),
                    version=maven_elem.get("version", ""),
                )
                driver.maven_deps.append(dep)

                # Add to plugin-level deps (deduplicated later)
                plugin.all_maven_deps.append(dep)

            plugin.drivers.append(driver)

    return plugin


def find_existing_plugin_dir(driver_id: str) -> Optional[Path]:
    """Find existing plugin directory for a driver ID."""
    # Try exact match first
    plugin_name = driver_id.replace("-jdbc", "").replace("_", "")

    # Common mappings
    mappings = {
        "postgres-jdbc": "postgresql",
        "postgres-timescale-jdbc": "timescaledb",
        "postgres-yugabytedb-jdbc": "yugabytedb",
        "postgres-cockroach-jdbc": "cockroachdb",
        "postgres-redshift-jdbc": "redshift",
        "postgres-materialize-jdbc": "materialize",
        "postgres-edb-jdbc": "edb",
        "postgres-gcloud-jdbc": "gcloudpostgresql",
        "postgres-cratedb-jdbc": "cratedb",
        "postgres-risingwave-jdbc": "risingwave",
        "postgres-greenplum-jdbc": "greenplum",
        "yellowbrick-jdbc": "yellowbrick",
        "mysql-jdbc": "mysql",
        "mariadb-jdbc": "mariadb",
        "oracle-jdbc": "oracle",
        "sqlite-jdbc": "sqlite",
    }

    if driver_id in mappings:
        plugin_name = mappings[driver_id]

    plugin_dir = DBEAR_PLUGINS_DIR / f"dbear-plugin-{plugin_name}"
    if plugin_dir.exists():
        return plugin_dir

    # Try fuzzy match
    for p in DBEAR_PLUGINS_DIR.iterdir():
        if p.is_dir() and p.name.startswith("dbear-plugin-"):
            if (
                plugin_name in p.name
                or p.name.replace("dbear-plugin-", "") in driver_id
            ):
                return p

    return None


def get_primary_driver_id(plugin: PluginInfo) -> str:
    """Get the primary driver ID (usually the first one or the one matching plugin name)."""
    if not plugin.drivers:
        return ""

    # Try to find driver matching plugin name
    for driver in plugin.drivers:
        if plugin.plugin_id in driver.id or driver.id.startswith(plugin.plugin_id):
            return driver.id

    # Return first driver
    return plugin.drivers[0].id


def copy_java_code(source_plugin_dir: Path, dest_plugin_dir: Path, plugin_id: str):
    """Copy Java source code from existing plugin to consolidated plugin."""
    src_java_dir = source_plugin_dir / "src" / "main" / "java"
    dest_java_dir = dest_plugin_dir / "src" / "main" / "java"

    if not src_java_dir.exists():
        print(f"    Warning: No Java source in {source_plugin_dir.name}")
        return

    # Copy all Java files
    for java_file in src_java_dir.rglob("*.java"):
        rel_path = java_file.relative_to(src_java_dir)
        dest_file = dest_java_dir / rel_path
        dest_file.parent.mkdir(parents=True, exist_ok=True)

        # Read and potentially modify the Java file
        content = java_file.read_text()

        # Update package references if needed (keep as-is for now)
        dest_file.write_text(content)


def deduplicate_maven_deps(deps: list[MavenDependency]) -> list[MavenDependency]:
    """Remove duplicate Maven dependencies."""
    seen = set()
    unique = []
    for dep in deps:
        key = (dep.group_id, dep.artifact_id)
        if key not in seen:
            seen.add(key)
            unique.append(dep)
    return unique


def create_pom_xml(plugin: PluginInfo) -> str:
    """Generate pom.xml for consolidated plugin."""
    deps = deduplicate_maven_deps(plugin.all_maven_deps)
    deps_xml = "\n".join(dep.to_xml() for dep in deps)

    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                             http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>org.dbear</groupId>
        <artifactId>dbear-plugins</artifactId>
        <version>0.1.0-SNAPSHOT</version>
        <relativePath>../../pom.xml</relativePath>
    </parent>

    <artifactId>dbear-plugin-{plugin.plugin_id}</artifactId>
    <packaging>jar</packaging>

    <name>DBear Plugin - {plugin.name}</name>
    <description>{plugin.description}</description>

    <dependencies>
        <!-- DBear Plugin API -->
        <dependency>
            <groupId>org.dbear</groupId>
            <artifactId>dbear-plugin-api</artifactId>
            <version>${{project.version}}</version>
        </dependency>

        <!-- PF4J -->
        <dependency>
            <groupId>org.pf4j</groupId>
            <artifactId>pf4j</artifactId>
        </dependency>

        <!-- JDBC Drivers -->
{deps_xml}

        <!-- Logging -->
        <dependency>
            <groupId>org.slf4j</groupId>
            <artifactId>slf4j-api</artifactId>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-compiler-plugin</artifactId>
            </plugin>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-jar-plugin</artifactId>
                <configuration>
                    <archive>
                        <manifestEntries>
                            <Plugin-Id>{plugin.plugin_id}</Plugin-Id>
                            <Plugin-Version>${{project.version}}</Plugin-Version>
                            <Plugin-Provider>DBear</Plugin-Provider>
                            <Plugin-Class>org.dbear.plugin.{plugin.plugin_id}.{plugin.name.replace(" ", "")}Plugin</Plugin-Class>
                        </manifestEntries>
                    </archive>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>
"""


def consolidate_plugin(plugin: PluginInfo, dry_run: bool = False):
    """Consolidate a single plugin."""
    print(f"\n{'[DRY RUN] ' if dry_run else ''}Consolidating: {plugin.plugin_id}")
    print(f"  Name: {plugin.name}")
    print(f"  Drivers: {len(plugin.drivers)}")
    for driver in plugin.drivers:
        print(f"    - {driver.name} ({driver.id})")

    if dry_run:
        return

    # Create consolidated plugin directory
    plugin_dir = CONSOLIDATED_DIR / f"dbear-plugin-{plugin.plugin_id}"
    plugin_dir.mkdir(parents=True, exist_ok=True)

    # Create directory structure
    (plugin_dir / "src" / "main" / "java").mkdir(parents=True, exist_ok=True)
    (plugin_dir / "src" / "main" / "resources").mkdir(parents=True, exist_ok=True)

    # Copy plugin.xml from generated
    generated_xml = (
        GENERATED_DIR
        / f"dbear-plugin-{plugin.plugin_id}"
        / "src"
        / "main"
        / "resources"
        / "plugin.xml"
    )
    dest_xml = plugin_dir / "src" / "main" / "resources" / "plugin.xml"
    if generated_xml.exists():
        shutil.copy2(generated_xml, dest_xml)
        print(f"  ✅ Copied plugin.xml")
    else:
        print(f"  ⚠️  Warning: No generated plugin.xml found at {generated_xml}")

    # Find and copy Java code from primary driver's plugin
    primary_driver_id = get_primary_driver_id(plugin)
    source_plugin_dir = find_existing_plugin_dir(primary_driver_id)

    if source_plugin_dir:
        print(f"  📁 Using Java code from: {source_plugin_dir.name}")
        copy_java_code(source_plugin_dir, plugin_dir, plugin.plugin_id)
        print(f"  ✅ Copied Java source code")
    else:
        print(
            f"  ⚠️  Warning: No existing plugin found for primary driver {primary_driver_id}"
        )
        print(f"     You'll need to create Java code manually")

    # Generate pom.xml
    pom_content = create_pom_xml(plugin)
    pom_path = plugin_dir / "pom.xml"
    pom_path.write_text(pom_content)
    print(f"  ✅ Generated pom.xml with {len(plugin.all_maven_deps)} dependencies")


def update_parent_pom(plugins: list[PluginInfo], dry_run: bool = False):
    """Update parent pom.xml with consolidated modules."""
    parent_pom = DBEAR_PLUGINS_DIR / "pom.xml"

    if not parent_pom.exists():
        print("\n⚠️  Warning: Parent pom.xml not found")
        return

    print(f"\n{'[DRY RUN] ' if dry_run else ''}Updating parent pom.xml...")

    content = parent_pom.read_text()

    modules_start = content.find("<modules>")
    modules_end = content.find("</modules>")

    if modules_start == -1 or modules_end == -1:
        print("  ⚠️  Warning: No <modules> element found in parent pom.xml")
        return

    if dry_run:
        old_modules_count = content[modules_start:modules_end].count("<module>")
        print(
            f"  Would replace {old_modules_count} modules with {len(plugins)} consolidated modules"
        )
        return

    modules_lines = ["    <modules>", "        <module>dbear-plugin-api</module>"]

    for plugin in sorted(plugins, key=lambda p: p.plugin_id):
        modules_lines.append(
            f"        <module>consolidated/dbear-plugin-{plugin.plugin_id}</module>"
        )

    modules_lines.append("    </modules>")
    new_modules = "\n".join(modules_lines)

    new_content = (
        content[:modules_start]
        + new_modules
        + content[modules_end + len("</modules>") :]
    )

    parent_pom.write_text(new_content)
    print(f"  ✅ Updated with {len(plugins)} consolidated modules")


def main():
    parser = argparse.ArgumentParser(description="Consolidate DBear plugins")
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Show what would be done without making changes",
    )
    args = parser.parse_args()

    print("=" * 60)
    print("DBear Plugin Consolidation")
    print("=" * 60)
    print()

    if not GENERATED_DIR.exists():
        print(f"Error: Generated directory not found: {GENERATED_DIR}")
        print("Run extract-dbeaver-drivers.py first")
        return

    # Parse all generated plugin.xml files
    plugins = []
    for plugin_dir in sorted(GENERATED_DIR.iterdir()):
        if not plugin_dir.is_dir():
            continue

        xml_path = plugin_dir / "src" / "main" / "resources" / "plugin.xml"
        if not xml_path.exists():
            continue

        plugin = parse_generated_plugin_xml(xml_path)
        if plugin and plugin.drivers:
            plugins.append(plugin)

    print(f"Found {len(plugins)} plugins to consolidate")
    print(f"Total drivers: {sum(len(p.drivers) for p in plugins)}")
    print()

    # Show consolidation summary
    print("Consolidation Summary:")
    print("-" * 60)
    multi_driver_plugins = [p for p in plugins if len(p.drivers) > 1]
    for plugin in sorted(multi_driver_plugins, key=lambda p: -len(p.drivers)):
        print(f"  {plugin.plugin_id}: {len(plugin.drivers)} drivers")
    print()

    # Consolidate each plugin
    if not args.dry_run:
        CONSOLIDATED_DIR.mkdir(parents=True, exist_ok=True)

    for plugin in plugins:
        consolidate_plugin(plugin, dry_run=args.dry_run)

    # Update parent pom.xml
    update_parent_pom(plugins, dry_run=args.dry_run)

    print()
    print("=" * 60)
    if args.dry_run:
        print("DRY RUN COMPLETE - No changes made")
        print("Run without --dry-run to apply changes")
    else:
        print("CONSOLIDATION COMPLETE")
        print(f"Created {len(plugins)} consolidated plugins in:")
        print(f"  {CONSOLIDATED_DIR}")
        print()
        print("Next steps:")
        print("  1. Review generated plugins in dbear-plugins/consolidated/")
        print("  2. Build: cd dbear-plugins && ./mvnw clean compile")
        print("  3. Fix any compilation errors")
    print("=" * 60)


if __name__ == "__main__":
    main()
