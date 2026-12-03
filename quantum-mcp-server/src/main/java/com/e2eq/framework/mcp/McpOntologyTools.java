package com.e2eq.framework.mcp;

import com.e2eq.framework.api.agent.AgentExecuteHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exposes ontology relationship and predicate discovery as MCP tools.
 *
 * Each tool passes its arguments to {@link AgentExecuteHandler}, so these calls get the same caller
 * setup, permission check and hooks as the gateway tools. The ontology reads are in OntologyToolService.
 *
 * @see com.e2eq.framework.api.agent.OntologyToolService
 */
@Authenticated
public class McpOntologyTools {

    @Inject
    AgentExecuteHandler agentExecuteHandler;

    @Inject
    ObjectMapper objectMapper;

    @Tool(description = "Find ontology relationships (edges) for an entity. "
            + "Returns outgoing edges (entity -> target), incoming edges (source -> entity), or both. "
            + "Each edge includes: predicate, source/destination entity ID and type, and whether it is inferred or derived.")
    String query_relationships(
            @ToolArg(description = "The entity ID to find relationships for (e.g. the refName or ObjectId hex string of the entity)") String entityId,
            @ToolArg(description = "Direction: 'out' for outgoing edges FROM this entity, 'in' for incoming edges TO this entity, 'both' for all. Default: 'both'", required = false, defaultValue = "both") String direction,
            @ToolArg(description = "Optional predicate filter - only return edges with this predicate (e.g. 'placedInOrg', 'canSeeLocation')", required = false) String predicate,
            @ToolArg(description = "Optional tenant realm. Only your own tenant can be read; when omitted, yours is used.", required = false) String realm) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("entityId", entityId);
        if (direction != null) args.put("direction", direction);
        if (predicate != null) args.put("predicate", predicate);
        if (realm != null && !realm.isBlank()) args.put("realm", realm);
        return executeAndSerialize("query_relationships", args);
    }

    @Tool(description = "List ontology predicates (relationship types) defined in the TBox schema. "
            + "Returns predicate name, domain (source type), range (target type), and characteristics "
            + "(transitive, symmetric, functional, inferred). Use this to discover what relationship types exist before querying edges.")
    String query_predicates(
            @ToolArg(description = "Optional filter: only return predicates where this is the domain (source entity type), e.g. 'Associate'", required = false) String domainFilter,
            @ToolArg(description = "Optional filter: only return predicates where this is the range (target entity type), e.g. 'Location'", required = false) String rangeFilter,
            @ToolArg(description = "Optional tenant realm. Only your own tenant can be read; when omitted, yours is used.", required = false) String realm) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (domainFilter != null) args.put("domainFilter", domainFilter);
        if (rangeFilter != null) args.put("rangeFilter", rangeFilter);
        if (realm != null && !realm.isBlank()) args.put("realm", realm);
        return executeAndSerialize("query_predicates", args);
    }

    /** Runs the tool through the handler and serializes the response entity to JSON. */
    private String executeAndSerialize(String tool, Map<String, Object> arguments) {
        try {
            Response response = agentExecuteHandler.execute(tool, arguments);
            Object entity = response.getEntity();
            if (entity == null) {
                return "{\"status\":" + response.getStatus() + "}";
            }
            return objectMapper.writeValueAsString(entity);
        } catch (Exception e) {
            return "{\"error\":\"ExecutionFailed\",\"message\":\"" + escapeJson(e.getMessage()) + "\"}";
        }
    }

    private static String escapeJson(String s) {
        if (s == null) return "null";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}
