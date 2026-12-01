package com.e2eq.framework.rest.resources;

import com.e2eq.framework.model.persistent.base.DataDomain;
import com.e2eq.framework.model.persistent.base.EntityReference;
import com.e2eq.framework.model.persistent.morphia.CredentialRepo;
import com.e2eq.framework.model.persistent.morphia.RealmRepo;
import com.e2eq.framework.model.persistent.morphia.UserProfileRepo;
import com.e2eq.framework.model.security.CredentialUserIdPassword;
import com.e2eq.framework.model.security.DomainContext;
import com.e2eq.framework.model.security.Realm;
import com.e2eq.framework.model.security.UserProfile;
import com.e2eq.framework.model.securityrules.PrincipalContext;
import com.e2eq.framework.model.securityrules.SecurityContext;
import com.e2eq.framework.security.IdentityAssembler;
import com.e2eq.framework.util.EnvConfigUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.security.Principal;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Container-free unit tests: GET /security/me combines principal and credential roles whichever record it answers with.
 * A UserProfile has no roles of its own, so before MOV-14083 a user with a profile got a /me without roles.
 */
public class SecurityResourceMeRolesTest {

    private static final String SYSTEM_REALM = "system-com";
    private static final String TENANT_REALM = "tenant-com";
    private static final String USER_ID = "user@example.com";
    private static final String SUBJECT = "user-subject";
    private static final String[] CREDENTIAL_ROLES = {"user", "portal-associate", "project-manager"};

    @AfterEach
    public void clearSecurityContext() {
        SecurityContext.clear();
    }

    @Test
    public void credentialOnlyReturnsCredentialRoles() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));

        Map<String, Object> body = callMe(credentials, new StubUserProfileRepo());

        assertNull(body.get("fname"), "with no profile, /me answers with the credential");
        assertEquals(List.of(CREDENTIAL_ROLES), roles(body));
    }

    @Test
    public void credentialWithTenantRealmProfileReturnsCredentialRoles() throws Exception {
        // An associate's UserProfile lives in the tenant's realm, found through the credential's default realm.
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putByUserId(TENANT_REALM, profile("Tenant"));

        Map<String, Object> body = callMe(credentials, profiles);

        assertEquals("Tenant", body.get("fname"), "/me should answer with the tenant realm profile");
        assertEquals(List.of(CREDENTIAL_ROLES), roles(body));
        assertEquals(TENANT_REALM, body.get("defaultRealm"));
    }

    @Test
    public void credentialWithSystemRealmProfileBySubjectReturnsCredentialRoles() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putBySubject(SYSTEM_REALM, profile("System"));

        Map<String, Object> body = callMe(credentials, profiles);

        assertEquals("System", body.get("fname"), "/me should answer with the system realm profile");
        assertEquals(List.of(CREDENTIAL_ROLES), roles(body));
    }

    @Test
    public void profileWithCredentialWithoutRolesReturnsEmptyRoles() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(null));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putBySubject(SYSTEM_REALM, profile("System"));

        Map<String, Object> body = callMe(credentials, profiles);

        assertEquals(List.of(), roles(body));
    }

    @Test
    public void credentialWithoutRolesReturnsEmptyRoles() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(null));

        Map<String, Object> body = callMe(credentials, new StubUserProfileRepo());

        assertEquals(List.of(), roles(body));
    }

    @Test
    public void profileWithoutCredentialReturnsEmptyRoles() throws Exception {
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putBySubject(SYSTEM_REALM, profile("System"));

        Map<String, Object> body = callMe(new StubCredentialRepo(), profiles);

        assertEquals("System", body.get("fname"));
        assertEquals(List.of(), roles(body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"credential", "tenantProfile", "systemProfile"})
    public void combinesPrincipalAndCredentialRolesWithoutDuplicates(String recordType) throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(new String[]{"user", "portal-associate", "project-manager", "project-manager"}));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        if (recordType.equals("tenantProfile")) {
            profiles.putByUserId(TENANT_REALM, profile("Tenant"));
        } else if (recordType.equals("systemProfile")) {
            profiles.putBySubject(SYSTEM_REALM, profile("System"));
        }
        setPrincipalRoles(new String[]{"user", "idp-only", "group-only", "group-only"});

        Map<String, Object> body = callMe(credentials, profiles, Set.of("user", "idp-only"));

        assertEquals(List.of("user", "idp-only", "group-only", "portal-associate", "project-manager"), roles(body));
        String expectedName = switch (recordType) {
            case "tenantProfile" -> "Tenant";
            case "systemProfile" -> "System";
            default -> null;
        };
        assertEquals(expectedName, body.get("fname"));
    }

    @Test
    public void fallsBackToSecurityIdentityRolesWithoutPrincipalContext() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));

        Map<String, Object> body = callMe(credentials, new StubUserProfileRepo(), Set.of("user", "idp-only"));

        assertEquals(Set.of("user", "idp-only", "portal-associate", "project-manager"), Set.copyOf(roles(body)));
        assertEquals(4, roles(body).size(), "overlapping roles must be returned only once");
    }

    @Test
    public void profileWithoutCredentialStillReturnsPrincipalRoles() throws Exception {
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putBySubject(SYSTEM_REALM, profile("System"));
        setPrincipalRoles(new String[]{"user", "idp-only", "group-only"});

        Map<String, Object> body = callMe(new StubCredentialRepo(), profiles);

        assertEquals(List.of("user", "idp-only", "group-only"), roles(body));
    }

    @Test
    public void ignoresBlankRolesAndUsesResolvedPrincipalInsteadOfRawIdentity() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(new String[]{"credential-only", "user", null, "", " "}));
        setPrincipalRoles(new String[]{"user", "group-only", null, "", " "});

        Map<String, Object> body = callMe(credentials, new StubUserProfileRepo(), Set.of("unresolved-role"));

        assertEquals(List.of("user", "group-only", "credential-only"), roles(body));
    }

    @Test
    public void credentialWithoutRolesStillReturnsIdentityRoles() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(null));

        Map<String, Object> body = callMe(credentials, new StubUserProfileRepo(), Set.of("idp-only"));

        assertEquals(List.of("idp-only"), roles(body));
    }

    @Test
    public void canonicalIdentityWithSystemRealmProfileFindsCredentialByIdpSubject() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putBySubject(SYSTEM_REALM, profile("System"));

        Map<String, Object> body = callMeAs(credentials, profiles, Set.of(), USER_ID, SUBJECT);

        assertEquals("System", body.get("fname"));
        assertEquals(List.of(CREDENTIAL_ROLES), roles(body));
        assertEquals(TENANT_REALM, body.get("defaultRealm"), "the credential must be found, so its realm is added");
        assertEquals(SUBJECT, body.get("sub"));
    }

    @Test
    public void canonicalIdentityWithTenantRealmProfileFindsCredentialByIdpSubject() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putByUserId(TENANT_REALM, profile("Tenant"));

        Map<String, Object> body = callMeAs(credentials, profiles, Set.of(), USER_ID, SUBJECT);

        assertEquals("Tenant", body.get("fname"), "the tenant profile is reached through the credential");
        assertEquals(List.of(CREDENTIAL_ROLES), roles(body));
    }

    @Test
    public void userIdPrincipalWithoutIdpSubjectFindsCredentialByUserId() throws Exception {
        StubCredentialRepo credentials = new StubCredentialRepo();
        credentials.put(credential(CREDENTIAL_ROLES));
        StubUserProfileRepo profiles = new StubUserProfileRepo();
        profiles.putByUserId(SYSTEM_REALM, profile("System"));

        Map<String, Object> body = callMeAs(credentials, profiles, Set.of(), USER_ID, null);

        assertEquals("System", body.get("fname"));
        assertEquals(List.of(CREDENTIAL_ROLES), roles(body));
        assertEquals(TENANT_REALM, body.get("defaultRealm"));
    }

    private static void setPrincipalRoles(String[] roles) {
        SecurityContext.setPrincipalContext(new PrincipalContext.Builder()
                .withUserId(USER_ID)
                .withDefaultRealm(TENANT_REALM)
                .withDataDomain(DataDomain.builder()
                        .orgRefName("org1")
                        .accountNum("acct1")
                        .tenantId("t1")
                        .dataSegment(0)
                        .ownerId(USER_ID)
                        .build())
                .withRoles(roles)
                .withScope("AUTHENTICATED")
                .build());
    }

    private static Map<String, Object> callMe(StubCredentialRepo credentials, StubUserProfileRepo profiles)
            throws Exception {
        return callMe(credentials, profiles, Set.of());
    }

    private static Map<String, Object> callMe(StubCredentialRepo credentials, StubUserProfileRepo profiles,
                                              Set<String> identityRoles) throws Exception {
        return callMeAs(credentials, profiles, identityRoles, SUBJECT, null);
    }

    /** {@code idpSubject} non-null builds a canonical identity: principal is the userId, the subject is in idp-sub. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> callMeAs(StubCredentialRepo credentials, StubUserProfileRepo profiles,
                                                Set<String> identityRoles, String principalName, String idpSubject)
            throws Exception {
        SecurityResource resource = new SecurityResource();
        EnvConfigUtils env = new EnvConfigUtils();
        env.setSystemRealm(SYSTEM_REALM);

        QuarkusSecurityIdentity.Builder identity = QuarkusSecurityIdentity.builder()
                .setPrincipal(new QuarkusPrincipal(principalName))
                .addRoles(identityRoles);
        if (idpSubject != null) {
            identity.addAttribute(IdentityAssembler.ATTR_IDP_SUBJECT, idpSubject);
        }
        setField(resource, "securityIdentity", identity.build());
        setField(resource, "credentialRepo", credentials);
        setField(resource, "userProfileRepo", profiles);
        setField(resource, "realmRepo", new StubRealmRepo());
        setField(resource, "objectMapper", new ObjectMapper());
        setField(resource, "envConfigUtils", env);

        Response response = resource.me(jaxRsContext(principalName));
        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus(), String.valueOf(response.getEntity()));
        return (Map<String, Object>) response.getEntity();
    }

    @SuppressWarnings("unchecked")
    private static List<String> roles(Map<String, Object> body) {
        assertTrue(body.containsKey("roles"), "/me must always include roles: " + body.keySet());
        Object roles = body.get("roles");
        assertInstanceOf(List.class, roles, "roles must be a list: " + roles);
        return (List<String>) roles;
    }

    private static CredentialUserIdPassword credential(String[] roles) {
        return CredentialUserIdPassword.builder()
                .userId(USER_ID)
                .subject(SUBJECT)
                .domainContext(DomainContext.builder()
                        .tenantId("t1")
                        .defaultRealm(TENANT_REALM)
                        .orgRefName("org1")
                        .accountId("acct1")
                        .build())
                .lastUpdate(new Date())
                .roles(roles)
                .build();
    }

    private static UserProfile profile(String fname) {
        return UserProfile.builder()
                .userId(USER_ID)
                .email(USER_ID)
                .fname(fname)
                .credentialUserIdPasswordRef(EntityReference.builder()
                        .entityRefName(SUBJECT)
                        .entityDisplayName(USER_ID)
                        .build())
                .build();
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field f = SecurityResource.class.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static jakarta.ws.rs.core.SecurityContext jaxRsContext(String principalName) {
        return new jakarta.ws.rs.core.SecurityContext() {
            @Override
            public Principal getUserPrincipal() {
                return () -> principalName;
            }

            @Override
            public boolean isUserInRole(String role) {
                return false;
            }

            @Override
            public boolean isSecure() {
                return false;
            }

            @Override
            public String getAuthenticationScheme() {
                return "Bearer";
            }
        };
    }

    private static class StubCredentialRepo extends CredentialRepo {
        private CredentialUserIdPassword credential;

        void put(CredentialUserIdPassword credential) {
            this.credential = credential;
        }

        @Override
        public Optional<CredentialUserIdPassword> findBySubject(String subject, String realmId, boolean ignoreRules) {
            return Optional.ofNullable(credential).filter(c -> subject.equals(c.getSubject()));
        }

        @Override
        public Optional<CredentialUserIdPassword> findByUserId(String userId, String realmId, boolean ignoreRules) {
            return Optional.ofNullable(credential).filter(c -> userId.equals(c.getUserId()));
        }
    }

    private static class StubUserProfileRepo extends UserProfileRepo {
        private final Map<String, UserProfile> byRealmUserId = new HashMap<>();
        private final Map<String, UserProfile> byRealmSubject = new HashMap<>();

        void putByUserId(String realm, UserProfile profile) {
            byRealmUserId.put(realm + "|" + profile.getUserId(), profile);
        }

        void putBySubject(String realm, UserProfile profile) {
            byRealmSubject.put(realm + "|" + SUBJECT, profile);
        }

        @Override
        public Optional<UserProfile> getByUserIdWithIgnoreRules(String realm, String userId) {
            return Optional.ofNullable(byRealmUserId.get(realm + "|" + userId));
        }

        @Override
        public Optional<UserProfile> getBySubject(String realm, String subject) {
            return Optional.ofNullable(byRealmSubject.get(realm + "|" + subject));
        }

        @Override
        public UserProfile fillUIActions(UserProfile model) {
            return model;
        }
    }

    private static class StubRealmRepo extends RealmRepo {
        @Override
        public List<Realm> computeAllowedRealms(CredentialUserIdPassword credential) {
            return List.of();
        }
    }
}
