package org.dbear.plugin.api.nosql.turso;

import java.util.List;

public record TursoGroupInfo(
    String name,
    String uuid,
    String primaryRegion,
    List<String> locations,
    boolean archived,
    String version
) {}
