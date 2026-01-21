package org.dbear.plugin.questdb;

import org.pf4j.Plugin;

public class QuestDBPlugin extends Plugin {
    @Override
    public void start() {
        log.debug("QuestDB plugin started");
    }

    @Override
    public void stop() {
        log.debug("QuestDB plugin stopped");
    }
}
