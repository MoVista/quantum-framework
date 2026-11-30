package com.e2eq.framework.api.agent.hook;

import com.e2eq.framework.model.securityrules.PrincipalContext;

import java.util.Map;

/** One agent tool call, as hooks see it. */
public record AgentToolCall(String tool, ToolAccess access, PrincipalContext caller, Map<String, Object> arguments) {
}
