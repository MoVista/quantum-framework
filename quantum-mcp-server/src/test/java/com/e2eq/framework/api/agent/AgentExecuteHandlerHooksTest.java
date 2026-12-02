package com.e2eq.framework.api.agent;

import com.e2eq.framework.api.agent.hook.AgentToolCall;
import com.e2eq.framework.api.agent.hook.AgentToolHook;
import com.e2eq.framework.api.agent.hook.AgentToolHooks;
import com.e2eq.framework.api.agent.hook.ToolAccess;
import com.e2eq.framework.model.persistent.base.DataDomain;
import com.e2eq.framework.model.securityrules.PrincipalContext;
import com.e2eq.framework.model.securityrules.ResourceContext;
import com.e2eq.framework.model.securityrules.SecurityContext;
import com.e2eq.framework.rest.filters.SecurityFilter;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * How AgentExecuteHandler connects to the hooks. The rules for the hooks themselves are in
 * AgentToolHooksTest. An unknown tool name skips the gateway, so only the handler's own wiring runs.
 */
class AgentExecuteHandlerHooksTest {

    private static final String TOOL = "demo_tool";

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
        handler.toolHooks = new AgentToolHooks() {
            @Override
            public Response run(AgentToolCall call, Supplier<Response> tool) {
                return AgentToolHooks.run(call, tool, List.of(hooks));
            }
        };
        return handler;
    }

    @Test
    void withNoHooksTheCallBehavesAsBefore() {
        Response response = handlerWith().execute(TOOL, Map.of());

        assertEquals(400, response.getStatus());
        assertEquals("UnknownTool", ((Map<?, ?>) response.getEntity()).get("error"));
    }

    @Test
    void hooksSeeTheToolArgumentsCallerAndLabel() {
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
        assertEquals(ToolAccess.UNKNOWN, seen.get(0).access());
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
    void aCallDeniedByPermissionStillReachesTheHooks() {
        List<String> seen = new ArrayList<>();
        AgentExecuteHandler handler = handlerWith(new AgentToolHook() {
            @Override
            public Optional<String> before(AgentToolCall call) {
                seen.add("before:" + call.access());
                return Optional.empty();
            }

            @Override
            public void after(AgentToolCall call, Response response) {
                seen.add("after:" + response.getStatus());
            }
        });
        handler.securityFilter = new SecurityFilter() {
            @Override
            public boolean isAllowed(PrincipalContext principal, ResourceContext resource) {
                return false;
            }
        };

        Response response = handler.execute("query_find", Map.of("rootType", "Location"));

        assertEquals(403, response.getStatus());
        assertEquals("AccessDenied", ((Map<?, ?>) response.getEntity()).get("error"));
        assertEquals(List.of("before:READ", "after:403"), seen);
    }

    @Test
    void everyToolHasALabel() {
        AgentExecuteHandler.TOOLS.forEach((name, spec) ->
                assertNotEquals(ToolAccess.UNKNOWN, spec.access(), name + " has no label"));
    }
}
