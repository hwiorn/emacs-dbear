#!/usr/bin/env python3
"""Check that a release ships exactly the runtime artifacts for its Maven reactor."""

import filecmp
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def verify(directory: Path, tag: str) -> None:
    parent = Path(__file__).resolve().parents[1] / "dbear-plugins"
    pom = ET.parse(parent / "pom.xml")
    version = pom.findtext("{*}version")
    if not version or tag != f"v{version}":
        raise SystemExit(f"Tag {tag} does not match DBear version {version}")

    bridge = f"dbear-jdbc-{version}.jar"
    expected = {bridge, "dbear-jdbc.jar"}
    for module in pom.findall("{*}modules/{*}module"):
        if module.text == "dbear-plugin-api":
            continue
        artifact = ET.parse(parent / module.text / "pom.xml").findtext("{*}artifactId")
        name = f"{artifact}-{version}.jar"
        if not artifact or name in expected:
            raise SystemExit(f"Missing or duplicate artifact ID for {module.text}")
        expected.add(name)

    actual = set()
    for path in directory.glob("*.jar"):
        if not path.is_file() or not path.stat().st_size:
            raise SystemExit(f"Empty or invalid JAR: {path.name}")
        actual.add(path.name)
    if expected != actual or len(expected) <= 2:
        raise SystemExit(f"Missing: {sorted(expected - actual)}; unexpected: {sorted(actual - expected)}")
    if not filecmp.cmp(directory / bridge, directory / "dbear-jdbc.jar", shallow=False):
        raise SystemExit("JDBC bridge alias differs from the versioned JAR")
    print(f"Verified {len(expected) - 2} runtime plugins and both JDBC bridge JARs for {tag}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit(f"Usage: {sys.argv[0]} RELEASE_DIR TAG")
    verify(Path(sys.argv[1]), sys.argv[2])
