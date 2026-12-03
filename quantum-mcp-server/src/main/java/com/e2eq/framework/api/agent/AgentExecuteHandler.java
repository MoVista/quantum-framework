package com.e2eq.framework.api.agent;

import com.e2eq.framework.api.agent.hook.AgentToolCall;
import com.e2eq.framework.api.agent.hook.AgentToolHooks;
import com.e2eq.framework.api.agent.hook.ToolAccess;
import com.e2eq.framework.api.query.QueryGatewayResource;
import com.e2eq.framework.model.securityrules.PrincipalContext;
import com.e2eq.framework.model.securityrules.ResourceContext;
import com.e2eq.framework.model.securityrules.SecurityContext;
import com.e2eq.framework.rest.filters.SecurityFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import java.util.Map;

/**
 * Executes gateway tools by name with the given arguments. Delegates to QueryGatewayResource.
 * Realm is resolved from arguments.realm or the current principal's default realm.
 *
 * @see AgentResource
 * @see QueryGatewayResource
 * @see TenantAgentConfigResolver
 */
@ApplicationScoped
public class AgentExecuteHandler {

    @Inject
    QueryGatewayResource queryGatewayResource;

    @Inject
    ObjectMapper objectMapper;

    @Inject
    SecurityFilter securityFilter;

    /** Runs every call between the registered hooks. With no hooks registered it just runs the call. */
    @Inject
    AgentToolHooks toolHooks;

    @Inject
    OntologyToolService ontologyTools;

    /**
     * A tool's permission action (the gateway action the REST endpoint for that tool is authorized
     * under) and what it does to data.
     */
    record ToolSpec(String action, ToolAccess access) {
    }

    /** Every tool this handler runs: the one list of tool names, permission actions and labels. */
    static final Map<String, ToolSpec> TOOLS = Map.ofEntries(
            Map.entry("query_rootTypes", new ToolSpec("listRootTypes", ToolAccess.READ)),
            Map.entry("query_plan", new ToolSpec("plan", ToolAccess.READ)),
            Map.entry("query_find", new ToolSpec("find", ToolAccess.READ)),
            Map.entry("query_count", new ToolSpec("count", ToolAccess.READ)),
            Map.entry("query_save", new ToolSpec("save", ToolAccess.WRITE)),
            Map.entry("query_delete", new ToolSpec("delete", ToolAccess.WRITE)),
            Map.entry("query_deleteMany", new ToolSpec("deleteMany", ToolAccess.BULK)),
            Map.entry("query_import_analyze", new ToolSpec("importAnalyze", ToolAccess.BULK)),
            Map.entry("query_import_rows", new ToolSpec("importRows", ToolAccess.BULK)),
            Map.entry("query_import_commit", new ToolSpec("importCommit", ToolAccess.BULK)),
            Map.entry("query_import_cancel", new ToolSpec("importCancel", ToolAccess.BULK)),
            Map.entry("query_export", new ToolSpec("export", ToolAccess.BULK)),
            Map.entry("query_relationships", new ToolSpec("relationships", ToolAccess.READ)),
            Map.entry("query_predicates", new ToolSpec("predicates", ToolAccess.READ)));

    /**
     * Executes a gateway tool by name.
     *
     * @param tool      tool name (e.g. query_find, query_rootTypes)
     * @param arguments map of arguments (rootType, query, realm, page, sort, entity, id, etc.)
     * @return response from the underlying gateway operation
     */
    public Response execute(String tool, Map<String, Object> arguments) {
        if (tool == null || tool.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "ToolRequired", "message", "tool is required"))
                    .build();
        }
        Map<String, Object> args = arguments != null ? arguments : Map.of();

        // Callers reach this without the gateway's own REST pre-authorization: MCP tool calls never
        // pass through the SecurityFilter, and /api/agent/execute is @Authenticated, which skips it.
        // Establish the caller's security context if needed; the permission check runs inside the
        // hooks (see authorizeAndDispatch) so hooks also hear about denied and failed calls.
        boolean establishedContext = false;
        try {
            if (SecurityContext.getPrincipalContext().isEmpty()) {
                // No principal means the SecurityFilter did not run for this call, so any request
                // still recorded on this thread belongs to an earlier one.
                SecurityFilter.clearCurrentRequest();
                // Take ownership before building: building runs property resolvers whose repository
                // lookups can set a principal on this thread, and if one then fails, the finally
                // block must still clear it so the next call on this worker starts empty.
                establishedContext = true;
                SecurityContext.setPrincipalContext(securityFilter.buildPrincipalContextForCurrentIdentity(null));
            }
            ToolSpec spec = TOOLS.get(tool);
            AgentToolCall call = new AgentToolCall(tool, spec != null ? spec.access() : ToolAccess.UNKNOWN,
                    SecurityContext.getPrincipalContext().orElse(null), args);
            return toolHooks.run(call, () -> authorizeAndDispatch(tool, spec, args));
        } catch (WebApplicationException e) {
            return failure(e);
        } finally {
            if (establishedContext) {
                // No response filter runs for MCP calls, so clear what the REST filter would clear.
                SecurityContext.clear();
                com.e2eq.framework.security.runtime.RuleContext.clearRequestCache();
            }
        }
    }

    /** Checks the caller's permission for the tool, then runs it. Gateway errors become responses. */
    private Response authorizeAndDispatch(String tool, ToolSpec spec, Map<String, Object> arguments) {
        boolean pushedResource = false;
        try {
            if (spec != null) {
                PrincipalContext principal = SecurityContext.getPrincipalContext().orElseThrow();
                ResourceContext gatewayResource = new ResourceContext.Builder()
                        .withArea("integration")
                        .withFunctionalDomain("query")
                        .withAction(spec.action())
                        .build();
                if (!securityFilter.isAllowed(principal, gatewayResource)) {
                    return Response.status(Response.Status.FORBIDDEN)
                            .entity(Map.of("error", "AccessDenied", "message", String.format(
                                    "Access denied: user=%s, area=integration, domain=query, action=%s",
                                    principal.getUserId(), spec.action())))
                            .build();
                }
                // Run the tool as the gateway resource, as the REST endpoint does, so repository
                // calls it makes directly (import sessions) get that resource's rule filters.
                SecurityContext.pushResourceContext(gatewayResource);
                pushedResource = true;
            }
            return dispatch(tool, arguments);
        } catch (WebApplicationException e) {
            return failure(e);
        } finally {
            if (pushedResource) {
                SecurityContext.popResourceContext();
            }
        }
    }

    private static Response failure(WebApplicationException e) {
        int status = e.getResponse() != null ? e.getResponse().getStatus() : 500;
        return Response.status(status)
                .entity(Map.of("error", status == 403 ? "AccessDenied" : "RequestFailed",
                        "message", String.valueOf(e.getMessage())))
                .build();
    }

    private Response dispatch(String tool, Map<String, Object> arguments) {
        return switch (tool) {
            case "query_rootTypes" -> {
                QueryGatewayResource.RootTypesResponse r = queryGatewayResource.listRootTypes();
                yield Response.ok(r).build();
            }
            case "query_plan" -> {
                QueryGatewayResource.PlanRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.PlanRequest.class);
                QueryGatewayResource.PlanResponse r = queryGatewayResource.plan(req);
                yield Response.ok(r).build();
            }
            case "query_find" -> {
                QueryGatewayResource.FindRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.FindRequest.class);
                yield queryGatewayResource.find(req);
            }
            case "query_save" -> {
                QueryGatewayResource.SaveRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.SaveRequest.class);
                yield queryGatewayResource.save(req);
            }
            case "query_delete" -> {
                QueryGatewayResource.DeleteRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.DeleteRequest.class);
                yield queryGatewayResource.delete(req);
            }
            case "query_deleteMany" -> {
                QueryGatewayResource.DeleteManyRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.DeleteManyRequest.class);
                yield queryGatewayResource.deleteMany(req);
            }
            case "query_count" -> {
                QueryGatewayResource.CountRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.CountRequest.class);
                yield queryGatewayResource.count(req);
            }
            case "query_import_analyze" -> {
                QueryGatewayResource.ImportAnalyzeRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.ImportAnalyzeRequest.class);
                yield queryGatewayResource.importAnalyze(req);
            }
            case "query_import_rows" -> {
                QueryGatewayResource.ImportRowsRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.ImportRowsRequest.class);
                yield queryGatewayResource.importRows(req);
            }
            case "query_import_commit" -> {
                QueryGatewayResource.ImportCommitRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.ImportCommitRequest.class);
                yield queryGatewayResource.importCommit(req);
            }
            case "query_import_cancel" -> {
                QueryGatewayResource.ImportCancelRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.ImportCancelRequest.class);
                yield queryGatewayResource.importCancel(req);
            }
            case "query_export" -> {
                QueryGatewayResource.ExportRequest req = objectMapper.convertValue(arguments, QueryGatewayResource.ExportRequest.class);
                yield queryGatewayResource.export(req);
            }
            case "query_relationships" -> ontologyTools.relationships(arguments);
            case "query_predicates" -> ontologyTools.predicates(arguments);
            default -> Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "UnknownTool", "message", "Unknown tool: " + tool,
                            "availableTools", TOOLS.keySet().stream().sorted().toList()))
                    .build();
        };
    }
}
