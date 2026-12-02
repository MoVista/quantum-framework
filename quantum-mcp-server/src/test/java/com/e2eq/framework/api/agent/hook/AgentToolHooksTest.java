package com.e2eq.framework.api.agent.hook;

import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/** The rules for running a tool call between hooks. No CDI needed. */
class AgentToolHooksTest {

    private final List<String> events = new ArrayList<>();
    private final AgentToolCall call =
            new AgentToolCall("demo_tool", ToolAccess.READ, null, new HashMap<>(Map.of("k", "v")));
    private boolean toolRan;
    private final Supplier<Response> tool = () -> {
        toolRan = true;
        return Response.ok().build();
    };

    /** Records its calls; can refuse, throw, or set its order. */
    private class Recorder implements AgentToolHook {
        final String name;
        int order;
        String refusal;
        boolean failBefore;
        boolean failAfter;

        Recorder(String name) {
            this.name = name;
        }

        @Override
        public Optional<String> before(AgentToolCall c) {
            events.add(name + ".before");
            if (failBefore) {
                throw new IllegalStateException("boom");
            }
            return Optional.ofNullable(refusal);
        }

        @Override
        public void after(AgentToolCall c, Response r) {
            events.add(name + ".after:" + r.getStatus());
            if (failAfter) {
                throw new IllegalStateException("boom");
            }
        }

        @Override
        public int order() {
            return order;
        }
    }

    @Test
    void noHooksJustRunsTheTool() {
        assertEquals(200, AgentToolHooks.run(call, tool, List.of()).getStatus());
        assertTrue(toolRan);
    }

    @Test
    void beforeRunsByOrderAndAfterInReverse() {
        Recorder a = new Recorder("a");
        Recorder b = new Recorder("b");
        b.order = -1;

        AgentToolHooks.run(call, tool, List.of(a, b));

        assertEquals(List.of("b.before", "a.before", "a.after:200", "b.after:200"), events);
    }

    @Test
    void aRefusalStopsTheCallAndIsStillReported() {
        Recorder a = new Recorder("a");
        Recorder b = new Recorder("b");
        b.order = 1;
        b.refusal = "not today";
        Recorder c = new Recorder("c");
        c.order = 2;

        Response response = AgentToolHooks.run(call, tool, List.of(a, b, c));

        assertEquals(403, response.getStatus());
        Map<?, ?> body = (Map<?, ?>) response.getEntity();
        assertEquals("NotAllowedForAgent", body.get("error"));
        assertEquals("not today", body.get("message"));
        assertFalse(toolRan);
        assertEquals(List.of("a.before", "b.before", "b.after:403", "a.after:403"), events);
    }

    @Test
    void aBeforeThatThrowsRefusesTheCall() {
        Recorder a = new Recorder("a");
        a.failBefore = true;

        assertEquals(403, AgentToolHooks.run(call, tool, List.of(a)).getStatus());
        assertFalse(toolRan);
    }

    @Test
    void anAfterThatThrowsDoesNotChangeTheResponse() {
        Recorder a = new Recorder("a");
        Recorder b = new Recorder("b");
        b.order = 1;
        b.failAfter = true;

        assertEquals(200, AgentToolHooks.run(call, tool, List.of(a, b)).getStatus());
        assertEquals(List.of("a.before", "b.before", "b.after:200", "a.after:200"), events);
    }

    @Test
    void aFailedToolIsReportedToHooksThenRethrown() {
        Supplier<Response> failing = () -> {
            throw new IllegalStateException("db down");
        };

        assertThrows(IllegalStateException.class,
                () -> AgentToolHooks.run(call, failing, List.of(new Recorder("a"))));
        assertEquals(List.of("a.before", "a.after:500"), events);
    }

    @Test
    void hooksCannotChangeTheArguments() {
        assertThrows(UnsupportedOperationException.class, () -> call.arguments().put("k", "changed"));
    }

    @Test
    void aMissingLabelIsUnknown() {
        assertEquals(ToolAccess.UNKNOWN, new AgentToolCall("x", null, null, null).access());
    }
}
