package com.saumya.pos.tenant;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the tenant lifecycle service's internal identity and public storefront
 * projection ports to their reviewed production adapters. Public storefront
 * discovery is intentionally delegated through CatalogService; identity
 * revalidation remains inside MembershipService before an actor context exists.
 */
class TenantLifecycleTrustedCallerInventoryTest {

    @Test
    void membershipStateRevalidationRemainsInsideMembershipService() throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*isActive\\s*\\("),
            "com/saumya/pos/membership/MembershipService.java",
            "com/saumya/pos/integration/InboxService.java");
    }

    @Test
    void tenantSummaryReadsRemainInsideReviewedIdentityPlatformAndDomainAdapters()
            throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*get\\s*\\("),
            "com/saumya/pos/membership/MembershipService.java",
            "com/saumya/pos/platform/PlatformAdminService.java",
            "com/saumya/pos/catalog/CatalogService.java",
            "com/saumya/pos/marketplace/LocalCustomerRequestMail.java",
            "com/saumya/pos/retail/VendorWorkspaceDisplayService.java",
            "com/saumya/pos/subscription/TenantSubscriptionServiceImpl.java",
            "com/saumya/pos/marketplace/MarketplaceEnquiryService.java",
            "com/saumya/pos/platform/PlatformSupportServiceImpl.java",
            "com/saumya/pos/subscription/MockSubscriptionBillingJob.java");
    }

    @Test
    void tenantLifecycleRowLockRemainsInsideReviewedMarketplacePlatformAndScheduledCallers() throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*lockActive\\s*\\("),
            "com/saumya/pos/marketplace/MarketplaceEnquiryService.java",
            "com/saumya/pos/platform/PlatformConfigurationServiceImpl.java",
            "com/saumya/pos/subscription/MockSubscriptionBillingJob.java");
    }
    @Test
    void publicSellerAndOnlineBranchProjectionsRemainBehindCatalogService()
            throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*selectedOnlineVendor\\s*\\("),
            "com/saumya/pos/catalog/CatalogService.java");
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*activeVendor\\s*\\("),
            "com/saumya/pos/catalog/CatalogService.java");
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*allowsOnline\\s*\\("),
            "com/saumya/pos/catalog/CatalogService.java");
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*onlineBranch\\s*\\("),
            "com/saumya/pos/catalog/CatalogService.java");
    }

    @Test
    void platformMarketplaceSlugLookupRemainsBehindConfigurationWritePermission() throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*findBySlug\\s*\\("),
            "com/saumya/pos/platform/PlatformConfigurationServiceImpl.java");
        assertInvocationFollowsGuard("com/saumya/pos/platform/PlatformConfigurationServiceImpl.java",
            "requireActor(actor);", "tenants.findBySlug(");
    }

    @Test
    void platformTenantDirectoryAndStatusCountsRemainBehindDistinctReadPermissions() throws Exception {
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*search\\s*\\("),
            "com/saumya/pos/platform/PlatformAdminService.java");
        assertCallSites(Pattern.compile("\\btenants\\s*\\.\\s*statusCounts\\s*\\("),
            "com/saumya/pos/platform/PlatformAdminService.java");
        assertInvocationFollowsGuard("com/saumya/pos/platform/PlatformAdminService.java",
            "require(\"PLATFORM_TENANT_VIEW\");", "tenants.search(");
        assertInvocationFollowsGuard("com/saumya/pos/platform/PlatformAdminService.java",
            "require(\"PLATFORM_ANALYTICS_VIEW\");", "tenants.statusCounts(");
    }
    private static void assertCallSites(Pattern invocation, String... expected) throws Exception {
        Path sourceRoot = sourceRoot();
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    // TenantService's own `tenants` repository field exposes methods
                    // with the same names as the application-service port. It is
                    // the implementation, not an external trusted caller.
                    .filter(path -> !sourceRoot.relativize(path).toString()
                        .replace(File.separatorChar, '/')
                        .equals("com/saumya/pos/tenant/TenantService.java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString()
                        .replace(File.separatorChar, '/'));
                }
            }
        }
        assertThat(callSites).containsExactlyInAnyOrder(expected);
    }

    private static void assertInvocationFollowsGuard(String sourceFile, String guard, String invocation)
            throws Exception {
        String source = Files.readString(sourceRoot().resolve(sourceFile));
        int guardIndex = source.indexOf(guard);
        int invocationIndex = source.indexOf(invocation);
        assertThat(guardIndex).as("guard %s must exist in %s", guard, sourceFile).isGreaterThanOrEqualTo(0);
        assertThat(invocationIndex).as("invocation %s must exist in %s", invocation, sourceFile).isGreaterThan(guardIndex);
    }
    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
