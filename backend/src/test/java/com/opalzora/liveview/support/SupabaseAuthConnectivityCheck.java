package com.opalzora.liveview.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * LOCAL / MANUAL ONLY — lives in src/test, never part of the production jar, never runs under
 * {@code mvnw verify} (it has a {@code main}, not a JUnit {@code @Test}).
 *
 * A read-only connectivity check against Supabase Auth's PUBLIC settings endpoint, using only the
 * project URL and the publishable (anon) key — both non-secret, both safe to hold in this environment.
 * It never touches the secret key, never signs anyone in, never creates or changes anything. It just
 * proves the URL and publishable key reach the intended Supabase project's Auth service.
 *
 *   SUPABASE_URL=https://<project-ref>.supabase.co \
 *   SUPABASE_PUBLISHABLE_KEY=<publishable key> \
 *   ./mvnw -q test-compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java \
 *     -Dexec.mainClass=com.opalzora.liveview.support.SupabaseAuthConnectivityCheck -Dexec.classpathScope=test
 */
public final class SupabaseAuthConnectivityCheck {

    private SupabaseAuthConnectivityCheck() {}

    public static void main(String[] args) throws Exception {
        String url = require("SUPABASE_URL");
        String publishableKey = require("SUPABASE_PUBLISHABLE_KEY");
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/auth/v1/settings"))
                .timeout(Duration.ofSeconds(10))
                .header("apikey", publishableKey)
                .GET()
                .build();

        System.out.println("GET " + base + "/auth/v1/settings (apikey not printed)");
        HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
        System.out.println("HTTP status: " + res.statusCode());
        System.out.println("Body: " + res.body());

        if (res.statusCode() == 200) {
            System.out.println();
            System.out.println("SUCCESS: the project URL and publishable key reach this Supabase project's Auth service.");
        } else if (res.statusCode() == 401 || res.statusCode() == 403) {
            System.out.println();
            System.out.println("REJECTED: the publishable key was not accepted for this project. Check SUPABASE_URL / SUPABASE_PUBLISHABLE_KEY.");
        } else {
            System.out.println();
            System.out.println("UNEXPECTED status — see body above.");
        }
    }

    private static String require(String envVar) {
        String v = System.getenv(envVar);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Set " + envVar + " as an environment variable before running this check.");
        }
        return v;
    }
}
