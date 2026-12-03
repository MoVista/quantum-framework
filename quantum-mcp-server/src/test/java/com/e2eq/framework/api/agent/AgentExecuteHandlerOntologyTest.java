package com.e2eq.framework.api.agent;

import com.e2eq.framework.api.agent.hook.AgentToolCall;
import com.e2eq.framework.api.agent.hook.AgentToolHook;
import com.e2eq.framework.api.agent.hook.AgentToolHooks;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The ontology tools get the same permission check and hooks as the gateway tools. */
class AgentExecuteHandlerOntologyTest {

    private final List<String> seen = new ArrayList<>();
    private final List<String> ontologyCalls = new ArrayList<>();
    private final List<String> checkedActions = new ArrayList<>();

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

    private AgentExecuteHandler handler(boolean allowed) {
        AgentExecuteHandler handler = new AgentExecuteHandler();
        AgentToolHook recorder = new AgentToolHook() {
            @Override
            public Optional<String> before(AgentToolCall call) {
                seen.add("before:" + call.tool() + ":" + call.access());
                return Optional.empty();
            }

            @Override
            public void after(AgentToolCall call, Response response) {
                seen.add("after:" + response.getStatus());
            }
        };
        handler.toolHooks = new AgentToolHooks() {
            @Override
            public Response run(AgentToolCall call, Supplier<Response> tool) {
                return AgentToolHooks.run(call, tool, List.of(recorder));
            }
        };
        handler.securityFilter = new SecurityFilter() {
            @Override
            public boolean isAllowed(PrincipalContext principal, ResourceContext resource) {
                checkedActions.add(resource.getAction());
                return allowed;
            }
        };
        handler.ontologyTools = new OntologyToolService() {
            @Override
            public Response relationships(Map<String, Object> args) {
                ontologyCalls.add("relationships");
                return Response.ok(Map.of("count", 0)).build();
            }

            @Override
            public Response predicates(Map<String, Object> args) {
                ontologyCalls.add("predicates");
                return Response.ok(Map.of("count", 0)).build();
            }
        };
        return handler;
    }

    @Test
    void relationshipsRunsWhenAllowedAndHooksSeeIt() {
        Response response = handler(true).execute("query_relationships", Map.of("entityId", "LOC-1"));

        assertEquals(200, response.getStatus());
        assertEquals(List.of("relationships"), ontologyCalls);
        assertEquals(List.of("relationships"), checkedActions);
        assertEquals(List.of("before:query_relationships:READ", "after:200"), seen);
    }

    @Test
    void predicatesIsCheckedUnderItsOwnAction() {
        handler(true).execute("query_predicates", Map.of());

        assertEquals(List.of("predicates"), checkedActions);
        assertEquals(List.of("predicates"), ontologyCalls);
    }

    @Test
    void aDeniedCallNeverReadsOntologyDataButStillReachesTheHooks() {
        Response response = handler(false).execute("query_relationships", Map.of("entityId", "LOC-1"));

        assertEquals(403, response.getStatus());
        assertEquals("AccessDenied", ((Map<?, ?>) response.getEntity()).get("error"));
        assertEquals(List.of(), ontologyCalls);
        assertEquals(List.of("before:query_relationships:READ", "after:403"), seen);
    }
}
