package com.e2eq.framework.api.agent;

import com.e2eq.framework.model.persistent.base.DataDomain;
import com.e2eq.framework.model.securityrules.PrincipalContext;
import com.e2eq.framework.model.securityrules.SecurityContext;
import com.e2eq.ontology.core.OntologyRegistry;
import com.e2eq.ontology.model.OntologyEdge;
import com.e2eq.ontology.repo.OntologyEdgeRepo;
import com.e2eq.ontology.runtime.TenantOntologyRegistryProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ontology reads for agent tools: an entity's relationships, and the relationship types.
 * Runs for the caller AgentExecuteHandler has already set up, in the caller's own tenant.
 * Knows nothing about MCP or hooks.
 */
@ApplicationScoped
public class OntologyToolService {

    @Inject
    OntologyEdgeRepo edgeRepo;

    @Inject
    TenantOntologyRegistryProvider registryProvider;

    public Response relationships(Map<String, Object> args) {
        PrincipalContext caller = SecurityContext.getPrincipalContext().orElseThrow();
        Response refused = refuseOtherTenant(caller, args);
        if (refused != null) {
            return refused;
        }
        String entityId = text(args, "entityId");
        if (entityId == null) {
            return error(Response.Status.BAD_REQUEST, "EntityIdRequired", "entityId is required");
        }
        String direction = Optional.ofNullable(text(args, "direction")).orElse("both").toLowerCase();
        String predicate = text(args, "predicate");
        DataDomain dataDomain = caller.getDataDomain();

        List<Map<String, Object>> edges = new ArrayList<>();
        if (direction.equals("out") || direction.equals("both")) {
            List<OntologyEdge> outgoing = predicate == null
                    ? edgeRepo.findBySrc(dataDomain, entityId)
                    : edgeRepo.findBySrcAndP(dataDomain, entityId, predicate);
            outgoing.forEach(e -> edges.add(edgeToMap(e, "outgoing")));
        }
        if (direction.equals("in") || direction.equals("both")) {
            List<OntologyEdge> incoming = predicate == null
                    ? edgeRepo.findByDst(dataDomain, entityId)
                    : edgeRepo.findByDstAndP(dataDomain, entityId, predicate);
            incoming.forEach(e -> edges.add(edgeToMap(e, "incoming")));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("entityId", entityId);
        result.put("direction", direction);
        result.put("count", edges.size());
        result.put("edges", edges);
        return Response.ok(result).build();
    }

    public Response predicates(Map<String, Object> args) {
        PrincipalContext caller = SecurityContext.getPrincipalContext().orElseThrow();
        Response refused = refuseOtherTenant(caller, args);
        if (refused != null) {
            return refused;
        }
        OntologyRegistry registry = registryProvider.getRegistryForRealm(caller.getDefaultRealm());
        if (registry == null) {
            return error(Response.Status.NOT_FOUND, "NoRegistry", "No ontology found for your tenant");
        }
        String domainFilter = text(args, "domainFilter");
        String rangeFilter = text(args, "rangeFilter");

        List<Map<String, Object>> predicates = new ArrayList<>();
        for (OntologyRegistry.PropertyDef p : registry.properties().values()) {
            if (domainFilter != null && !p.domain().map(domainFilter::equalsIgnoreCase).orElse(false)) {
                continue;
            }
            if (rangeFilter != null && !p.range().map(rangeFilter::equalsIgnoreCase).orElse(false)) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", p.name());
            entry.put("domain", p.domain().orElse(null));
            entry.put("range", p.range().orElse(null));
            entry.put("transitive", p.transitive());
            entry.put("symmetric", p.symmetric());
            entry.put("functional", p.functional());
            entry.put("inferred", p.inferred());
            p.inverseOf().ifPresent(inverse -> entry.put("inverseOf", inverse));
            if (p.subPropertyOf() != null && !p.subPropertyOf().isEmpty()) {
                entry.put("subPropertyOf", p.subPropertyOf());
            }
            predicates.add(entry);
        }
        predicates.sort(Comparator.comparing(m -> (String) m.get("name")));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", predicates.size());
        result.put("predicates", predicates);
        return Response.ok(result).build();
    }

    /** Null when the call is for the caller's own tenant, otherwise a refusal. */
    private static Response refuseOtherTenant(PrincipalContext caller, Map<String, Object> args) {
        String realm = text(args, "realm");
        if (realm == null || realm.equals(caller.getDefaultRealm())) {
            return null;
        }
        return error(Response.Status.FORBIDDEN, "AccessDenied", "This tool reads only your own tenant");
    }

    private static Map<String, Object> edgeToMap(OntologyEdge e, String direction) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("direction", direction);
        m.put("predicate", e.getP());
        m.put("src", e.getSrc());
        m.put("srcType", e.getSrcType());
        m.put("dst", e.getDst());
        m.put("dstType", e.getDstType());
        m.put("inferred", e.isInferred());
        m.put("derived", e.isDerived());
        if (e.getTs() != null) {
            m.put("timestamp", e.getTs().toInstant().toString());
        }
        return m;
    }

    private static String text(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    private static Response error(Response.Status status, String code, String message) {
        return Response.status(status).entity(Map.of("error", code, "message", message)).build();
    }
}
