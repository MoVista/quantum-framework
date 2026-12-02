package com.e2eq.framework.api.agent.hook;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Runs a tool call between the registered hooks.
 *
 * before() runs lowest order() first. The first refusal stops the call and the remaining before() calls.
 * A before() that throws refuses the call.
 *
 * after() runs in reverse for every hook whose before() ran, with the final response, whether the call
 * was allowed, refused, denied or failed. An after() that throws is logged and never changes the response.
 *
 * Hooks are looked up once per call, and dependent-scoped hooks are destroyed when the call ends.
 */
@ApplicationScoped
public class AgentToolHooks {

    private static final Logger LOG = Logger.getLogger(AgentToolHooks.class);

    @Inject
    Instance<AgentToolHook> beans;

    /** Runs the call between the registered hooks. */
    public Response run(AgentToolCall call, Supplier<Response> tool) {
        List<? extends Instance.Handle<AgentToolHook>> handles = beans.handlesStream().toList();
        try {
            return run(call, tool, handles.stream().map(Instance.Handle::get).toList());
        } finally {
            handles.forEach(Instance.Handle::close);
        }
    }

    /** Runs the call between the given hooks. Works without CDI. */
    public static Response run(AgentToolCall call, Supplier<Response> tool, List<AgentToolHook> hooks) {
        List<AgentToolHook> ordered = hooks.stream().sorted(Comparator.comparingInt(AgentToolHook::order)).toList();
        int entered = 0;
        Response response = null;
        try {
            for (AgentToolHook hook : ordered) {
                entered++;
                Optional<String> refusal = before(hook, call);
                if (refusal.isPresent()) {
                    response = Response.status(Response.Status.FORBIDDEN)
                            .entity(Map.of("error", "NotAllowedForAgent", "message", refusal.get()))
                            .build();
                    return response;
                }
            }
            response = tool.get();
            return response;
        } catch (RuntimeException | Error e) {
            response = Response.serverError()
                    .entity(Map.of("error", "ExecutionFailed", "message", String.valueOf(e.getMessage())))
                    .build();
            throw e;
        } finally {
            for (int i = entered - 1; i >= 0; i--) {
                after(ordered.get(i), call, response);
            }
        }
    }

    private static Optional<String> before(AgentToolHook hook, AgentToolCall call) {
        try {
            return Objects.requireNonNull(hook.before(call), "before() returned null");
        } catch (RuntimeException e) {
            LOG.errorf(e, "Agent tool hook %s failed before %s; refusing the call", hook.getClass().getName(), call.tool());
            return Optional.of("The call could not be checked");
        }
    }

    private static void after(AgentToolHook hook, AgentToolCall call, Response response) {
        try {
            hook.after(call, response);
        } catch (RuntimeException e) {
            LOG.warnf(e, "Agent tool hook %s failed after %s; the response is unchanged", hook.getClass().getName(), call.tool());
        }
    }
}
