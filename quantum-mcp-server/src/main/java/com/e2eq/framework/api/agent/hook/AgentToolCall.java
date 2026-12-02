package com.e2eq.framework.api.agent.hook;

import com.e2eq.framework.model.securityrules.PrincipalContext;

import java.util.Collections;
import java.util.Map;

/** One agent tool call, as hooks see it. Hooks get a read-only view of the arguments. */
public record AgentToolCall(String tool, ToolAccess access, PrincipalContext caller, Map<String, Object> arguments) {

    public AgentToolCall {
        access = access != null ? access : ToolAccess.UNKNOWN;
        arguments = arguments != null ? Collections.unmodifiableMap(arguments) : Map.of();
    }
}
