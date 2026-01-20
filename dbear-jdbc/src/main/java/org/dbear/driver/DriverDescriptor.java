package org.dbear.driver;

import java.util.List;

public record DriverDescriptor(
    String id,
    String label,
    String driverClass,
    String urlTemplate,
    int defaultPort,
    List<String> mavenArtifacts
) {}
