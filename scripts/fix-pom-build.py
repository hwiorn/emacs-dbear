#!/usr/bin/env python3
"""
Add PF4J manifest configuration to all plugin pom.xml files
"""

import os
import re
from pathlib import Path
import xml.etree.ElementTree as ET

PLUGINS_DIR = Path("dbear-plugins")


def fix_pom_xml(pom_path: Path):
    """Add PF4J manifest entries to pom.xml if missing"""

    with open(pom_path, "r") as f:
        content = f.read()

    if "<Plugin-Id>" in content:
        return False

    plugin_name = pom_path.parent.name.replace("dbear-plugin-", "")
    plugin_class_name = "".join(word.capitalize() for word in plugin_name.split("-"))

    plugin_id_match = re.search(r"<plugin\.id>([^<]+)</plugin\.id>", content)
    if not plugin_id_match:
        properties_section = f"""
    <properties>
        <plugin.id>{plugin_name}</plugin.id>
        <plugin.class>org.dbear.plugin.{plugin_name}.{plugin_class_name}Plugin</plugin.class>
        <plugin.version>${{project.version}}</plugin.version>
        <plugin.provider>DBear</plugin.provider>
    </properties>
"""
        if "<properties>" not in content:
            content = re.sub(r"(</description>)", r"\1" + properties_section, content)
        else:
            print(f"  ⚠️  Properties section exists but no plugin.id in {pom_path}")
            return False

    # Extract plugin.id from properties section
    plugin_id_match = re.search(r"<plugin\.id>([^<]+)</plugin\.id>", content)
    if not plugin_id_match:
        print(f"  ⚠️  No plugin.id property found in {pom_path}")
        return False

    # Check if <build> section exists
    if "<build>" not in content:
        # Need to add entire build section
        build_section = """
    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-jar-plugin</artifactId>
                <configuration>
                    <archive>
                        <manifestEntries>
                            <Plugin-Id>${plugin.id}</Plugin-Id>
                            <Plugin-Class>${plugin.class}</Plugin-Class>
                            <Plugin-Version>${plugin.version}</Plugin-Version>
                            <Plugin-Provider>${plugin.provider}</Plugin-Provider>
                        </manifestEntries>
                    </archive>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>"""
        # Replace closing </project> tag
        content = content.replace("</project>", build_section)

    elif "<plugins>" not in content:
        # Build section exists but no plugins
        plugins_section = """        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-jar-plugin</artifactId>
                <configuration>
                    <archive>
                        <manifestEntries>
                            <Plugin-Id>${plugin.id}</Plugin-Id>
                            <Plugin-Class>${plugin.class}</Plugin-Class>
                            <Plugin-Version>${plugin.version}</Plugin-Version>
                            <Plugin-Provider>${plugin.provider}</Plugin-Provider>
                        </manifestEntries>
                    </archive>
                </configuration>
            </plugin>
        </plugins>
    </build>"""
        content = content.replace("    </build>", plugins_section)

    elif "maven-jar-plugin" not in content:
        # Plugins section exists but no maven-jar-plugin
        jar_plugin = """            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-jar-plugin</artifactId>
                <configuration>
                    <archive>
                        <manifestEntries>
                            <Plugin-Id>${plugin.id}</Plugin-Id>
                            <Plugin-Class>${plugin.class}</Plugin-Class>
                            <Plugin-Version>${plugin.version}</Plugin-Version>
                            <Plugin-Provider>${plugin.provider}</Plugin-Provider>
                        </manifestEntries>
                    </archive>
                </configuration>
            </plugin>
        </plugins>"""
        content = content.replace("        </plugins>", jar_plugin)

    else:
        # maven-jar-plugin exists but no manifest entries
        manifest_entries = """                    <archive>
                        <manifestEntries>
                            <Plugin-Id>${plugin.id}</Plugin-Id>
                            <Plugin-Class>${plugin.class}</Plugin-Class>
                            <Plugin-Version>${plugin.version}</Plugin-Version>
                            <Plugin-Provider>${plugin.provider}</Plugin-Provider>
                        </manifestEntries>
                    </archive>
"""
        # Find the configuration closing tag for maven-jar-plugin
        if "<configuration>" in content and "maven-jar-plugin" in content:
            # Insert before </configuration>
            content = re.sub(
                r"(<artifactId>maven-jar-plugin</artifactId>\s*<configuration>)\s*(</configuration>)",
                r"\1\n" + manifest_entries + r"                \2",
                content,
            )
        else:
            # Add configuration section
            content = re.sub(
                r"(<artifactId>maven-jar-plugin</artifactId>)",
                r"\1\n                <configuration>\n"
                + manifest_entries
                + r"                </configuration>",
                content,
            )

    # Write back
    with open(pom_path, "w") as f:
        f.write(content)

    return True


def main():
    """Fix all plugin pom.xml files"""

    print("🔧 Fixing PF4J manifest configuration in pom.xml files...\n")

    fixed_count = 0
    skipped_count = 0

    # Find all plugin directories
    for plugin_dir in sorted(PLUGINS_DIR.glob("dbear-plugin-*")):
        if plugin_dir.name == "dbear-plugin-api":
            continue

        pom_path = plugin_dir / "pom.xml"
        if not pom_path.exists():
            print(f"⚠️  {plugin_dir.name}: No pom.xml found")
            continue

        if fix_pom_xml(pom_path):
            print(f"✅ {plugin_dir.name}: Added PF4J manifest configuration")
            fixed_count += 1
        else:
            print(f"⏭️  {plugin_dir.name}: Already has manifest configuration")
            skipped_count += 1

    print(f"\n📊 Summary:")
    print(f"  Fixed: {fixed_count}")
    print(f"  Skipped: {skipped_count}")
    print(f"  Total: {fixed_count + skipped_count}")


if __name__ == "__main__":
    main()
