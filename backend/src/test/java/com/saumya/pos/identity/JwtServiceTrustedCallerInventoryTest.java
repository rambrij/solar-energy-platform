package com.saumya.pos.identity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JWT encoding is an authentication-session concern; decoding is installed
 * only in the resource-server security chain. Keep both codec ports behind
 * those two reviewed production call sites.
 */
class JwtServiceTrustedCallerInventoryTest {

    @Test
    void decoderIsConsumedOnlyBySecurityFilterAndIssueOnlyByAuthenticatedSessionFactory() throws Exception {
        assertCallSites(Pattern.compile("\\\\bjwt\\\\s*\\\\.\\\\s*decoder\\\\s*\\\\("),
            "com/saumya/pos/Security.java");
        assertCallSites(Pattern.compile("\\\\bjwt\\\\s*\\\\.\\\\s*issue\\\\s*\\\\("),
            "com/saumya/pos/identity/AuthenticationService.java");

        String security = readSource("com/saumya/pos/Security.java");
        assertThat(security).contains(
            "SecurityFilterChain chain(HttpSecurity http,JwtService jwt,AuthenticationService identities",
            ".decoder(jwt.decoder())",
            "jwtAuthenticationConverter(identities::authenticate)");

        String authentication = readSource("com/saumya/pos/identity/AuthenticationService.java");
        assertThat(authentication).contains(
            "private final JwtService jwt;",
            "new Session(jwt.issue(account.username(),family,account.actorType(),account.tenantId(),account.membershipId()),300,account,refresh)");
    }

    private static void assertCallSites(Pattern invocation, String... expected) throws IOException {
        Path sourceRoot = sourceRoot();
        Set<String> callSites = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(sourceRoot)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                if (invocation.matcher(Files.readString(source)).find()) {
                    callSites.add(sourceRoot.relativize(source).toString()
                        .replace(java.io.File.separatorChar, '/'));
                }
            }
        }
        assertThat(callSites).containsExactlyInAnyOrder(expected);
    }

    private static String readSource(String relativePath) throws IOException {
        return Files.readString(sourceRoot().resolve(relativePath));
    }

    private static Path sourceRoot() {
        for (Path candidate : Set.of(Path.of("backend/src/main/java"), Path.of("src/main/java"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new AssertionError("Cannot locate backend production Java source root");
    }
}
