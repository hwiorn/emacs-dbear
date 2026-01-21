#!/usr/bin/env python3
"""
Verify all DBear plugins for correctness and completeness.
"""

import os
import re
import sys
from pathlib import Path
from dataclasses import dataclass
from typing import List, Optional

PLUGINS_DIR = Path("dbear-plugins")
API_PACKAGE = "org.dbear.plugin.api"


@dataclass
class PluginIssue:
    plugin: str
    severity: str  # ERROR, WARNING
    message: str
    file: Optional[str] = None


def check_plugin(plugin_name: str) -> List[PluginIssue]:
    issues = []
    plugin_dir = PLUGINS_DIR / f"dbear-plugin-{plugin_name}"

    if not plugin_dir.exists():
        issues.append(PluginIssue(plugin_name, "ERROR", "Plugin directory not found"))
        return issues

    java_dir = plugin_dir / "src/main/java/org/dbear/plugin" / plugin_name
    resources_dir = plugin_dir / "src/main/resources"

    # Check required files
    required_files = [
        (java_dir / f"{to_pascal_case(plugin_name)}Plugin.java", "Plugin class"),
        (
            java_dir / f"{to_pascal_case(plugin_name)}DriverProvider.java",
            "DriverProvider class",
        ),
        (
            java_dir / f"{to_pascal_case(plugin_name)}MetadataProvider.java",
            "MetadataProvider class",
        ),
        (resources_dir / "plugin.properties", "plugin.properties"),
    ]

    for file_path, desc in required_files:
        if not file_path.exists():
            issues.append(
                PluginIssue(plugin_name, "ERROR", f"Missing {desc}", str(file_path))
            )

    # Check pom.xml
    pom_file = plugin_dir / "pom.xml"
    if not pom_file.exists():
        issues.append(PluginIssue(plugin_name, "ERROR", "Missing pom.xml"))
    else:
        pom_content = pom_file.read_text()
        if "dbear-plugin-api" not in pom_content:
            issues.append(
                PluginIssue(
                    plugin_name,
                    "WARNING",
                    "pom.xml missing dbear-plugin-api dependency",
                )
            )

    # Check Java files for correct imports
    for java_file in java_dir.glob("*.java"):
        content = java_file.read_text()

        # Check for old API imports
        if "import org.dbear.plugin.DriverProvider;" in content:
            issues.append(
                PluginIssue(
                    plugin_name,
                    "ERROR",
                    "Using old API: org.dbear.plugin.DriverProvider",
                    java_file.name,
                )
            )
        if "import org.dbear.plugin.MetadataProvider;" in content:
            issues.append(
                PluginIssue(
                    plugin_name,
                    "ERROR",
                    "Using old API: org.dbear.plugin.MetadataProvider",
                    java_file.name,
                )
            )
        if "import org.dbear.plugin.model." in content:
            issues.append(
                PluginIssue(
                    plugin_name,
                    "ERROR",
                    "Using old API: org.dbear.plugin.model.*",
                    java_file.name,
                )
            )

        # Check for @Extension annotation on providers
        if "DriverProvider" in java_file.name or "MetadataProvider" in java_file.name:
            if "@Extension" not in content:
                issues.append(
                    PluginIssue(
                        plugin_name,
                        "WARNING",
                        "Missing @Extension annotation",
                        java_file.name,
                    )
                )

        # Check for correct package declaration
        expected_package = f"package org.dbear.plugin.{plugin_name};"
        if expected_package not in content:
            issues.append(
                PluginIssue(
                    plugin_name, "ERROR", f"Wrong package declaration", java_file.name
                )
            )

        # Check for basic syntax issues
        if content.count("{") != content.count("}"):
            issues.append(
                PluginIssue(plugin_name, "ERROR", "Mismatched braces", java_file.name)
            )

    # Check plugin.properties
    props_file = resources_dir / "plugin.properties"
    if props_file.exists():
        props_content = props_file.read_text()
        required_props = ["plugin.id", "plugin.class", "plugin.version"]
        for prop in required_props:
            if prop not in props_content:
                issues.append(
                    PluginIssue(
                        plugin_name, "ERROR", f"Missing {prop} in plugin.properties"
                    )
                )

    return issues


def to_pascal_case(name: str) -> str:
    special_cases = {
        "db2": "DB2",
        "db2i": "DB2i",
        "db2zos": "DB2zOS",
        "mssql": "MSSQL",
        "hsqldb": "HSQLDB",
        "h2": "H2",
        "neo4j": "Neo4j",
        "iotdb": "IoTDB",
        "gbase8s": "GBase8s",
        "tdengine": "TDengine",
    }
    if name in special_cases:
        return special_cases[name]
    return "".join(word.capitalize() for word in name.split("_"))


def get_all_plugins() -> List[str]:
    plugins = []
    for d in PLUGINS_DIR.iterdir():
        if (
            d.is_dir()
            and d.name.startswith("dbear-plugin-")
            and d.name != "dbear-plugin-api"
        ):
            plugins.append(d.name.replace("dbear-plugin-", ""))
    return sorted(plugins)


def main():
    print("=" * 60)
    print("DBear Plugin Verification Report")
    print("=" * 60)
    print()

    plugins = get_all_plugins()
    print(f"Found {len(plugins)} plugins to verify")
    print()

    all_issues = []
    plugins_with_errors = 0
    plugins_with_warnings = 0

    for plugin in plugins:
        issues = check_plugin(plugin)
        all_issues.extend(issues)

        errors = [i for i in issues if i.severity == "ERROR"]
        warnings = [i for i in issues if i.severity == "WARNING"]

        if errors:
            plugins_with_errors += 1
        elif warnings:
            plugins_with_warnings += 1

    # Print summary
    error_count = len([i for i in all_issues if i.severity == "ERROR"])
    warning_count = len([i for i in all_issues if i.severity == "WARNING"])

    print("-" * 60)
    print("SUMMARY")
    print("-" * 60)
    print(f"Total plugins: {len(plugins)}")
    print(f"Plugins with errors: {plugins_with_errors}")
    print(f"Plugins with warnings only: {plugins_with_warnings}")
    print(
        f"Clean plugins: {len(plugins) - plugins_with_errors - plugins_with_warnings}"
    )
    print()
    print(f"Total errors: {error_count}")
    print(f"Total warnings: {warning_count}")
    print()

    # Print errors
    if error_count > 0:
        print("-" * 60)
        print("ERRORS")
        print("-" * 60)
        for issue in all_issues:
            if issue.severity == "ERROR":
                file_info = f" ({issue.file})" if issue.file else ""
                print(f"  ❌ {issue.plugin}: {issue.message}{file_info}")
        print()

    # Print warnings
    if warning_count > 0:
        print("-" * 60)
        print("WARNINGS")
        print("-" * 60)
        for issue in all_issues:
            if issue.severity == "WARNING":
                file_info = f" ({issue.file})" if issue.file else ""
                print(f"  ⚠️  {issue.plugin}: {issue.message}{file_info}")
        print()

    # Exit code
    if error_count > 0:
        print("❌ Verification FAILED")
        sys.exit(1)
    elif warning_count > 0:
        print("⚠️  Verification passed with warnings")
        sys.exit(0)
    else:
        print("✅ All plugins verified successfully!")
        sys.exit(0)


if __name__ == "__main__":
    main()
