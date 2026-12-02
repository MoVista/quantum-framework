package com.e2eq.framework.api.agent.hook;

/** What a tool does to data. A fact about the tool, not a policy; hooks decide what to do with it. */
public enum ToolAccess {
    /** Only reads. */
    READ,
    /** Changes one record. */
    WRITE,
    /** Reads or changes many records at once. */
    BULK,
    /** Not labeled. Hooks should treat it as the riskiest case. */
    UNKNOWN
}
