package com.e2eq.framework.api.agent.hook;

import jakarta.ws.rs.core.Response;

import java.util.Optional;

/**
 * Runs around every agent tool call. Implement it as a CDI bean to add a rule or a record;
 * with no beans, calls behave as before. AgentToolHooks describes exactly when each method runs.
 */
public interface AgentToolHook {

    /** Before the tool runs. Return a reason to refuse the call, or empty to let it run. */
    default Optional<String> before(AgentToolCall call) {
        return Optional.empty();
    }

    /** After the call, with its final response: allowed, refused, denied or failed. */
    default void after(AgentToolCall call, Response response) {
    }

    /** Lower runs first. after() runs in the reverse order. */
    default int order() {
        return 0;
    }
}
