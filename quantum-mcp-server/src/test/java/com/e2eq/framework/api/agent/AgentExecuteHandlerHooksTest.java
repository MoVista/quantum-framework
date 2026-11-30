package com.e2eq.framework.api.agent;

import com.e2eq.framework.api.agent.hook.AgentToolCall;
import com.e2eq.framework.api.agent.hook.AgentToolHook;
import com.e2eq.framework.api.agent.hook.ToolAccess;
import com.e2eq.framework.model.persistent.base.DataDomain;
import com.e2eq.framework.model.securityrules.PrincipalContext;
import com.e2eq.framework.model.securityrules.SecurityContext;
import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Hook behavior in AgentExecuteHandler. Uses a tool name the handler does not know, so the
 * gateway and permission checks are skipped and only the hook handling is exercised.
 */
class AgentExecuteHandlerHooksTest {

    private static final String TOOL = "demo_tool";

    private final List<String> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        DataDomain dataDomain = new DataDomain();
        dataDomain.setOrgRefName("test-org");
        dataDomain.setAccountNum("0000000000");
        dataDomain.setTenantId("test.tenant");
        dataDomain.setOwnerId("test-user");
        dataDomain.setDataSegment(0);
        SecurityContext.setPrincipalContext(new PrincipalContext.Builder()
                .withDefaultRealm("test-tenant")
                .withDataDomain(dataDomain)
                .withUserId("test-user")
                .withScope("test")
                .build());
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    private AgentExecuteHandler handlerWith(AgentToolHook... hooks) {
        AgentExecuteHandler handler = new AgentExecuteHandler();
        handler.hooks = instanceOf(List.of(hooks));
        return handler;
    }

    /** A minimal Instance that only supports iteration, which is all the handler uses. */
    @SuppressWarnings("unchecked")
    private static Instance<AgentToolHook> instanceOf(List<AgentToolHook> hooks) {
        return (Instance<AgentToolHook>) Proxy.newProxyInstance(
                AgentToolHook.class.getClassLoader(), new Class<?>[] {Instance.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("iterator")) {
                        return hooks.iterator();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private AgentToolHook recording(String name) {
        return new AgentToolHook() {
            @Override
            public Optional<String> before(AgentToolCall call) {
                events.add(name + ".before");
                return Optional.empty();
            }

            @Override
            public void after(AgentToolCall call, Response response) {
                events.add(name + ".after");
            }
        };
    }

    @Test
    void withNoHooksTheCallBehavesAsBefore() {
        Response response = handlerWith().execute(TOOL, Map.of());

        assertEquals(400, response.getStatus());
        assertEquals("UnknownTool", ((Map<?, ?>) response.getEntity()).get("error"));
    }

    @Test
    void hooksRunBeforeThenAfterInOrder() {
        handlerWith(recording("a"), recording("b")).execute(TOOL, Map.of());

        assertEquals(List.of("a.before", "b.before", "a.after", "b.after"), events);
    }

    @Test
    void aRefusingHookReturns403AndSkipsTheToolAndAfterHooks() {
        AgentToolHook refuse = new AgentToolHook() {
            @Override
            public Optional<String> before(AgentToolCall call) {
                return Optional.of("not today");
            }
        };

        Response response = handlerWith(refuse, recording("later")).execute(TOOL, Map.of());

        assertEquals(403, response.getStatus());
        Map<?, ?> body = (Map<?, ?>) response.getEntity();
        assertEquals("NotAllowedForAgent", body.get("error"));
        assertEquals("not today", body.get("message"));
        assertTrue(events.isEmpty(), "hooks after the refusing one must not run: " + events);
    }

    @Test
    void hooksSeeTheToolArgumentsAndCaller() {
        List<AgentToolCall> seen = new ArrayList<>();
        AgentToolHook capture = new AgentToolHook() {
            @Override
            public Optional<String> before(AgentToolCall call) {
                seen.add(call);
                return Optional.empty();
            }
        };

        handlerWith(capture).execute(TOOL, Map.of("rootType", "Location"));

        assertEquals(1, seen.size());
        assertEquals(TOOL, seen.get(0).tool());
        assertEquals(Map.of("rootType", "Location"), seen.get(0).arguments());
        assertEquals("test-user", seen.get(0).caller().getUserId());
    }

    @Test
    void afterHookReceivesTheToolResponse() {
        List<Integer> statuses = new ArrayList<>();
        AgentToolHook capture = new AgentToolHook() {
            @Override
            public void after(AgentToolCall call, Response response) {
                statuses.add(response.getStatus());
            }
        };

        handlerWith(capture).execute(TOOL, Map.of());

        assertEquals(List.of(400), statuses);
    }

    @Test
    void toolAccessLabelsEveryKnownTool() {
        assertEquals(ToolAccess.READ, ToolAccess.of("query_find"));
        assertEquals(ToolAccess.WRITE, ToolAccess.of("query_save"));
        assertEquals(ToolAccess.BULK, ToolAccess.of("query_export"));
        assertNull(ToolAccess.of(TOOL));
    }
}
