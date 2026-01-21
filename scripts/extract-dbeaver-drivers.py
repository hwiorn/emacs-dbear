#!/usr/bin/env python3
"""
Extract driver definitions from DBeaver plugin.xml files and convert to DBear format.

This script:
1. Parses DBeaver's Eclipse/OSGI plugin.xml files
2. Extracts driver definitions (JDBC class, URL template, Maven coordinates, etc.)
3. Generates simplified DBear plugin.xml files

Usage:
    python3 scripts/extract-dbeaver-drivers.py
"""

import os
import re
import xml.etree.ElementTree as ET
from pathlib import Path
from dataclasses import dataclass, field
from typing import Optional

DBEAVER_PLUGINS_DIR = Path("references/dbeaver/plugins")
DBEAR_PLUGINS_DIR = Path("dbear-plugins")
OUTPUT_DIR = Path("dbear-plugins")


@dataclass
class MavenArtifact:
    group_id: str
    artifact_id: str
    version: str

    @classmethod
    def from_path(cls, path: str) -> Optional["MavenArtifact"]:
        """Parse maven:/group:artifact:version format"""
        if not path.startswith("maven:/"):
            return None
        parts = path[7:].split(":")
        if len(parts) >= 3:
            group_id = parts[0].replace("/", ".")
            version = parts[2]
            if "RELEASE[" in version:
                match = re.search(r"RELEASE\[([^\]]+)\]", version)
                version = match.group(1) if match else "RELEASE"
            elif version == "RELEASE":
                version = "RELEASE"
            return cls(group_id, parts[1], version)
        return None


@dataclass
class DriverProperty:
    name: str
    value: str


@dataclass
class DriverDefinition:
    id: str
    label: str
    driver_class: str
    sample_url: str
    default_port: str = ""
    default_database: str = ""
    default_user: str = ""
    icon: str = ""
    icon_big: str = ""
    description: str = ""
    web_url: str = ""
    categories: str = ""
    embedded: bool = False
    maven_artifacts: list = field(default_factory=list)
    properties: list = field(default_factory=list)
    parameters: list = field(default_factory=list)


@dataclass
class DatasourceDefinition:
    id: str
    label: str
    description: str = ""
    icon: str = ""
    dialect: str = ""
    drivers: list = field(default_factory=list)


def parse_dbeaver_plugin_xml(plugin_path: Path) -> list[DatasourceDefinition]:
    """Parse a DBeaver plugin.xml and extract datasource/driver definitions."""

    plugin_xml = plugin_path / "plugin.xml"
    if not plugin_xml.exists():
        return []

    try:
        tree = ET.parse(plugin_xml)
        root = tree.getroot()
    except ET.ParseError as e:
        print(f"  Error parsing {plugin_xml}: {e}")
        return []

    datasources = []

    for ext in root.findall(
        ".//extension[@point='org.jkiss.dbeaver.dataSourceProvider']"
    ):
        for ds_elem in ext.findall("datasource"):
            ds = DatasourceDefinition(
                id=ds_elem.get("id", ""),
                label=ds_elem.get("label", ""),
                description=ds_elem.get("description", ""),
                icon=ds_elem.get("icon", ""),
                dialect=ds_elem.get("dialect", ""),
            )

            drivers_elem = ds_elem.find("drivers")
            if drivers_elem is not None:
                for driver_elem in drivers_elem.findall("driver"):
                    driver = parse_driver_element(driver_elem)
                    if driver and driver.driver_class:
                        ds.drivers.append(driver)

            if ds.drivers:
                datasources.append(ds)

    return datasources


def parse_driver_element(driver_elem: ET.Element) -> Optional[DriverDefinition]:
    """Parse a single driver element."""

    driver_id = driver_elem.get("id", "")
    driver_class = driver_elem.get("class", "")

    if not driver_id or not driver_class:
        return None

    driver = DriverDefinition(
        id=driver_id,
        label=driver_elem.get("label", driver_id),
        driver_class=driver_class,
        sample_url=driver_elem.get("sampleURL", ""),
        default_port=driver_elem.get("defaultPort", ""),
        default_database=driver_elem.get("defaultDatabase", ""),
        default_user=driver_elem.get("defaultUser", ""),
        icon=driver_elem.get("icon", ""),
        icon_big=driver_elem.get("iconBig", ""),
        description=driver_elem.get("description", ""),
        web_url=driver_elem.get("webURL", ""),
        categories=driver_elem.get("categories", ""),
        embedded=driver_elem.get("embedded", "false").lower() == "true",
    )

    for file_elem in driver_elem.findall("file"):
        if file_elem.get("type") == "jar":
            path = file_elem.get("path", "")
            artifact = MavenArtifact.from_path(path)
            if artifact:
                driver.maven_artifacts.append(artifact)

    for prop_elem in driver_elem.findall("property"):
        name = prop_elem.get("name", "")
        value = prop_elem.get("value", "")
        if name and not name.startswith("@dbeaver"):
            driver.properties.append(DriverProperty(name, value))

    for param_elem in driver_elem.findall("parameter"):
        name = param_elem.get("name", "")
        value = param_elem.get("value", "")
        if name:
            driver.parameters.append(DriverProperty(name, value))

    return driver


def generate_dbear_plugin_xml(datasource: DatasourceDefinition) -> str:
    """Generate DBear plugin.xml content from datasource definition."""

    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        f'<dbear-plugin id="{datasource.id}" version="0.1.0">',
        f"    <name>{datasource.label}</name>",
        f"    <description>{datasource.description}</description>",
        "",
        "    <drivers>",
    ]

    for driver in datasource.drivers:
        lines.append(f'        <driver id="{driver.id}"')
        lines.append(f'                name="{driver.label}"')
        lines.append(f'                class="{driver.driver_class}"')
        lines.append(f'                url-template="{escape_xml(driver.sample_url)}"')
        if driver.default_port:
            lines.append(f'                default-port="{driver.default_port}"')
        if driver.default_database:
            lines.append(
                f'                default-database="{driver.default_database}"'
            )
        if driver.default_user:
            lines.append(f'                default-user="{driver.default_user}"')
        if driver.icon:
            lines.append(f'                icon="{driver.icon}"')
        if driver.embedded:
            lines.append(f'                embedded="true"')
        if driver.categories:
            lines.append(f'                categories="{driver.categories}"')
        lines.append(f'                description="{escape_xml(driver.description)}">')

        for artifact in driver.maven_artifacts:
            lines.append(
                f'            <maven group="{artifact.group_id}" artifact="{artifact.artifact_id}" version="{artifact.version}"/>'
            )

        if driver.properties:
            lines.append("            <properties>")
            for prop in driver.properties:
                lines.append(
                    f'                <property name="{prop.name}" value="{escape_xml(prop.value)}"/>'
                )
            lines.append("            </properties>")

        if driver.parameters:
            lines.append("            <parameters>")
            for param in driver.parameters:
                lines.append(
                    f'                <parameter name="{param.name}" value="{escape_xml(param.value)}"/>'
                )
            lines.append("            </parameters>")

        lines.append("        </driver>")
        lines.append("")

    lines.append("    </drivers>")
    lines.append("</dbear-plugin>")

    return "\n".join(lines)


def escape_xml(text: str) -> str:
    """Escape XML special characters."""
    if not text:
        return ""
    return (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', "&quot;")
        .replace("'", "&apos;")
    )


def get_dbeaver_plugins() -> list[Path]:
    """Get list of DBeaver extension plugin directories."""
    plugins = []
    for p in DBEAVER_PLUGINS_DIR.iterdir():
        if p.is_dir() and p.name.startswith("org.jkiss.dbeaver.ext."):
            if not p.name.endswith(".ui") and not p.name.endswith(".test"):
                plugins.append(p)
    return sorted(plugins)


def main():
    print("=" * 60)
    print("DBeaver → DBear Plugin Converter")
    print("=" * 60)
    print()

    if not DBEAVER_PLUGINS_DIR.exists():
        print(f"Error: DBeaver plugins directory not found: {DBEAVER_PLUGINS_DIR}")
        return

    dbeaver_plugins = get_dbeaver_plugins()
    print(f"Found {len(dbeaver_plugins)} DBeaver plugins\n")

    all_datasources = []
    plugin_mapping = {}

    for plugin_path in dbeaver_plugins:
        plugin_name = plugin_path.name.replace("org.jkiss.dbeaver.ext.", "")
        datasources = parse_dbeaver_plugin_xml(plugin_path)

        if datasources:
            total_drivers = sum(len(ds.drivers) for ds in datasources)
            print(
                f"✅ {plugin_name}: {len(datasources)} datasource(s), {total_drivers} driver(s)"
            )
            for ds in datasources:
                driver_names = [d.label for d in ds.drivers]
                print(f"   └─ {ds.id}: {', '.join(driver_names)}")
                all_datasources.append(ds)
                plugin_mapping[ds.id] = plugin_name
        else:
            print(f"⏭️  {plugin_name}: No drivers found")

    print()
    print("=" * 60)
    print("Summary")
    print("=" * 60)
    print(f"Total datasources: {len(all_datasources)}")
    print(f"Total drivers: {sum(len(ds.drivers) for ds in all_datasources)}")
    print()

    print("Generating DBear plugin.xml files...")
    output_dir = OUTPUT_DIR / "generated"
    output_dir.mkdir(parents=True, exist_ok=True)

    for ds in all_datasources:
        plugin_dir = output_dir / f"dbear-plugin-{ds.id}"
        plugin_dir.mkdir(exist_ok=True)
        resources_dir = plugin_dir / "src" / "main" / "resources"
        resources_dir.mkdir(parents=True, exist_ok=True)

        xml_content = generate_dbear_plugin_xml(ds)
        xml_path = resources_dir / "plugin.xml"
        with open(xml_path, "w") as f:
            f.write(xml_content)

        print(f"  Generated: {xml_path}")

    print()
    print("Driver consolidation report:")
    print("-" * 40)

    consolidation = {}
    for ds in all_datasources:
        if len(ds.drivers) > 1:
            consolidation[ds.id] = [d.label for d in ds.drivers]

    for ds_id, drivers in sorted(consolidation.items(), key=lambda x: -len(x[1])):
        print(f"  {ds_id} ({len(drivers)} drivers):")
        for d in drivers:
            print(f"    - {d}")

    print()
    print("Done!")


if __name__ == "__main__":
    main()
