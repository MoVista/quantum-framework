package com.e2eq.framework.api.agent;

import com.e2eq.framework.model.persistent.base.DataDomain;
import com.e2eq.framework.model.securityrules.PrincipalContext;
import com.e2eq.framework.model.securityrules.SecurityContext;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The checks that run before any ontology data is read. They need no database, so the service is
 * built without its repository.
 */
class OntologyToolServiceTest {

    private final OntologyToolService service = new OntologyToolService();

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

    private static String errorOf(Response response) {
        return (String) ((Map<?, ?>) response.getEntity()).get("error");
    }

    @Test
    void relationshipsRefusesAnotherTenant() {
        Response response = service.relationships(Map.of("entityId", "LOC-1", "realm", "other-tenant"));

        assertEquals(403, response.getStatus());
        assertEquals("AccessDenied", errorOf(response));
    }

    @Test
    void predicatesRefusesAnotherTenant() {
        Response response = service.predicates(Map.of("realm", "other-tenant"));

        assertEquals(403, response.getStatus());
        assertEquals("AccessDenied", errorOf(response));
    }

    @Test
    void relationshipsNeedsAnEntityId() {
        Response response = service.relationships(Map.of());

        assertEquals(400, response.getStatus());
        assertEquals("EntityIdRequired", errorOf(response));
    }
}
