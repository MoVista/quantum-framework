package com.e2eq.framework.api.agent.hook;

import java.util.Map;

/** What a tool does to data. A fact about the tool, not a policy; hooks decide what to do with it. */
public enum ToolAccess {
    READ, WRITE, BULK;

    private static final Map<String, ToolAccess> TOOLS = Map.ofEntries(
            Map.entry("query_rootTypes", READ),
            Map.entry("query_plan", READ),
            Map.entry("query_find", READ),
            Map.entry("query_count", READ),
            Map.entry("query_relationships", READ),
            Map.entry("query_predicates", READ),
            Map.entry("query_save", WRITE),
            Map.entry("query_delete", WRITE),
            Map.entry("query_deleteMany", BULK),
            Map.entry("query_export", BULK),
            Map.entry("query_import_analyze", BULK),
            Map.entry("query_import_rows", BULK),
            Map.entry("query_import_commit", BULK),
            Map.entry("query_import_cancel", BULK));

    /** The tool's access, or null for a tool not listed here. */
    public static ToolAccess of(String tool) {
        return TOOLS.get(tool);
    }
}
