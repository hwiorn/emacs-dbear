#!/usr/bin/env python3
"""
Fix RELEASE versions in plugin.xml files with actual versions.
"""

import os
import re
from pathlib import Path

# Known version mappings (from Maven Central or DBeaver sources)
VERSION_MAP = {
    # Cubrid
    "cubrid:cubrid-jdbc": "11.3.0.0206",
    # DB2 i (iSeries)
    "com.ibm.db2:jt400": "11.1",
    # DuckDB
    "org.duckdb:duckdb_jdbc": "1.1.3",
    # Generic drivers
    "com.informix:jdbc": "4.50.10",
    "com.teradata.jdbc:terajdbc": "20.00.00.15",
    "com.nuodb.jdbc:nuodb-jdbc": "24.0.0",
    "org.apache.phoenix:phoenix-queryserver-client": "5.1.3",
    "io.trino:trino-jdbc": "465",
    "com.dremio:dremio-jdbc-driver": "25.1.0",
    "org.apache.ignite:ignite-core": "2.16.0",
    "org.apache.drill.exec:drill-jdbc-all": "1.21.2",
    "org.apache.hive:hive-jdbc": "3.1.3",
    "org.apache.impala:impala-jdbc": "2.6.30",
    "org.apache.spark:spark-hive_2.12": "3.5.3",
    "org.apache.kyuubi:kyuubi-hive-jdbc-shaded": "1.10.0",
    "org.apache.derby:derby": "10.17.1.0",
    "org.hsqldb:hsqldb": "2.7.4",
    "com.intersystems:intersystems-jdbc": "3.8.4",
    "com.ingres.jdbc:iijdbc": "10.2-4.1.10",
    "com.mimer.jdbc:mimerjdbc": "3.49",
    "com.openlinksw:virtjdbc": "3.124",
    "com.machbase:machbase-jdbc": "8.0.0",
    "com.taosdata.jdbc:taos-jdbcdriver": "3.3.5",
    "com.dolphindb:jdbc": "1.30.23.7",
    "com.orientechnologies:orientdb-jdbc": "3.2.32",
    "com.facebook.presto:presto-jdbc": "0.289",
    "org.apache.solr:solr-solrj": "9.7.0",
    "org.monetdb:monetdb-jdbc": "3.4",
    "com.omnisci:omnisci-jdbc": "5.11.1",
    "io.crate:crate-jdbc": "2.7.0",
    "com.sqream:sqream-jdbc": "4.5.10",
    "org.apache.calcite:calcite-core": "1.37.0",
    "org.apache.kylin:kylin-jdbc": "5.0.1",
    "org.teiid:teiid-jdbc": "17.0.4",
    # Google Spanner
    "com.google.cloud:google-cloud-spanner-jdbc": "2.22.3",
    # H2GIS
    "org.orbisgis:h2gis": "2.2.0",
    "com.h2database:h2": "2.3.232",
    # SAP HANA
    "com.sap.cloud.db.jdbc:ngdbc": "2.21.16",
    # MS SQL Server
    "com.microsoft.sqlserver:mssql-jdbc": "12.8.1.jre11",
    "net.sourceforge.jtds:jtds": "1.3.1",
    # Ocient
    "com.ocient:ocient-jdbc": "3.1.0",
    # PostgreSQL
    "org.postgresql:postgresql": "42.7.4",
    "net.postgis:postgis-jdbc": "2023.1.0",
    "com.amazon.redshift:redshift-jdbc42": "2.1.0.32",
    # SQLite
    "org.xerial:sqlite-jdbc": "3.47.1.0",
    # TiDB
    "io.tidb:tidb-jdbc": "3.1.1",
    # Vertica
    "com.vertica.jdbc:vertica-jdbc": "24.3.0-0",
    # MySQL
    "com.mysql:mysql-connector-j": "9.1.0",
    # Google Cloud SQL
    "com.google.cloud.sql:postgres-socket-factory": "1.21.0",
    # Ocient (alternative artifact)
    "com.ocient:ocient-jdbc4": "3.1.0",
    # Google Spanner (alternative)
    "nl.topicus:spanner-jdbc": "3.4.2",
    # Generic drivers (additional)
    "net.sourceforge.csvjdbc:csvjdbc": "1.0.41",
    "io.github.jdbcx:jdbcx-driver": "0.7.0",
    "net.sf.ucanaccess:ucanaccess": "5.0.1",
    "io.snappydata:gemfirexd-client": "1.6.1",
    "org.spark-project.hive:hive-jdbc": "1.2.1.spark2",
    "org.apache.hadoop:hadoop-core": "1.2.1",
    "com.openlinksw:virtjdbc4_3": "3.124",
    "com.machbase:machjdbc": "8.0.0",
    "io.prestosql:presto-jdbc": "350",
    "monetdb:monetdb-jdbc": "3.4",
    "javax.xml.bind:jaxb-api": "2.3.1",
    # DB2 i (alternative)
    "net.sf.jt400:jt400": "20.0.7",
}


def fix_plugin_xml(xml_path: Path):
    """Fix RELEASE versions in a plugin.xml file."""
    with open(xml_path, "r", encoding="utf-8") as f:
        content = f.read()

    original_content = content

    # Find all maven dependencies with RELEASE version
    pattern = r'<maven\s+group="([^"]+)"\s+artifact="([^"]+)"\s+version="RELEASE"\s*/>'

    def replace_version(match):
        group = match.group(1)
        artifact = match.group(2)
        key = f"{group}:{artifact}"

        if key in VERSION_MAP:
            version = VERSION_MAP[key]
            print(f"  {key}: RELEASE -> {version}")
            return f'<maven group="{group}" artifact="{artifact}" version="{version}"/>'
        else:
            print(f"  WARNING: No version mapping for {key}")
            return match.group(0)

    content = re.sub(pattern, replace_version, content)

    if content != original_content:
        with open(xml_path, "w", encoding="utf-8") as f:
            f.write(content)
        return True
    return False


def fix_pom_xml(pom_path: Path):
    """Fix RELEASE versions in a pom.xml file."""
    with open(pom_path, "r", encoding="utf-8") as f:
        content = f.read()

    original_content = content

    pattern = r"<groupId>([^<]+)</groupId>\s*<artifactId>([^<]+)</artifactId>\s*<version>RELEASE</version>"

    def replace_version(match):
        group = match.group(1)
        artifact = match.group(2)
        key = f"{group}:{artifact}"

        if key in VERSION_MAP:
            version = VERSION_MAP[key]
            print(f"  {key}: RELEASE -> {version} (pom.xml)")
            return f"<groupId>{group}</groupId>\n            <artifactId>{artifact}</artifactId>\n            <version>{version}</version>"
        else:
            print(f"  WARNING: No version mapping for {key} (pom.xml)")
            return match.group(0)

    content = re.sub(pattern, replace_version, content, flags=re.MULTILINE)

    if content != original_content:
        with open(pom_path, "w", encoding="utf-8") as f:
            f.write(content)
        return True
    return False


def main():
    plugins_dir = Path(__file__).parent.parent / "dbear-plugins"

    print("Fixing RELEASE versions in plugin.xml and pom.xml files...\n")

    fixed_count = 0
    for plugin_dir in sorted(plugins_dir.iterdir()):
        if not plugin_dir.is_dir() or plugin_dir.name == "target":
            continue

        plugin_name = plugin_dir.name
        print(f"Checking {plugin_name}...")

        fixed = False

        xml_path = plugin_dir / "src" / "main" / "resources" / "plugin.xml"
        if xml_path.exists():
            if fix_plugin_xml(xml_path):
                fixed = True

        pom_path = plugin_dir / "pom.xml"
        if pom_path.exists():
            if fix_pom_xml(pom_path):
                fixed = True

        if fixed:
            fixed_count += 1
            print(f"  ✓ Fixed\n")
        else:
            print(f"  - No changes\n")

    print(f"\nFixed {fixed_count} plugins")


if __name__ == "__main__":
    main()
