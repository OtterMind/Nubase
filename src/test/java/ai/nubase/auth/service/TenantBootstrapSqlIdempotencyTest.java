package ai.nubase.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class TenantBootstrapSqlIdempotencyTest {

    private static final List<String> SCHEMA_RESOURCES = List.of(
            "db/supabase/init_auth_schema.sql",
            "db/supabase/init_storage_schema.sql",
            "db/supabase/init_mem_schema.sql",
            "db/supabase/init_ai_gateway_schema.sql",
            "db/supabase/init_assets_schema.sql"
    );

    @Test
    void schemaBootstrapTablesAndIndexesAreSafeToRerun() throws Exception {
        for (String resourcePath : SCHEMA_RESOURCES) {
            String sql = readResource(resourcePath);

            assertThat(Pattern.compile("(?mi)^\\s*CREATE\\s+TABLE\\s+(?!IF\\s+NOT\\s+EXISTS)")
                    .matcher(sql)
                    .find())
                    .as(resourcePath + " has a non-idempotent CREATE TABLE")
                    .isFalse();
            assertThat(Pattern.compile("(?mi)^\\s*CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+(?!IF\\s+NOT\\s+EXISTS)")
                    .matcher(sql)
                    .find())
                    .as(resourcePath + " has a non-idempotent CREATE INDEX")
                    .isFalse();
        }
    }

    @Test
    void bootstrapTriggersAreDroppedBeforeTheyAreRecreated() throws Exception {
        assertThat(readResource("db/supabase/init_auth_schema.sql"))
                .contains("DROP TRIGGER IF EXISTS update_users_updated_at ON auth.users;")
                .contains("DROP TRIGGER IF EXISTS update_sessions_updated_at ON auth.sessions;")
                .contains("DROP TRIGGER IF EXISTS update_refresh_tokens_updated_at ON auth.refresh_tokens;")
                .contains("DROP TRIGGER IF EXISTS update_identities_updated_at ON auth.identities;")
                .contains("DROP TRIGGER IF EXISTS update_mfa_factors_updated_at ON auth.mfa_factors;");
        assertThat(readResource("db/supabase/init_storage_schema.sql"))
                .contains("DROP TRIGGER IF EXISTS update_buckets_updated_at ON storage.buckets;")
                .contains("DROP TRIGGER IF EXISTS update_objects_updated_at ON storage.objects;")
                .contains("DROP TRIGGER IF EXISTS update_buckets_vectors_updated_at ON storage.buckets_vectors;")
                .contains("DROP TRIGGER IF EXISTS update_vector_indexes_updated_at ON storage.vector_indexes;");
        assertThat(readResource("db/supabase/init_roles.sql"))
                .contains("DROP EVENT TRIGGER IF EXISTS pgrst_watch;");
    }

    @Test
    void serviceRoleBypassRlsIsGuardedAndSplitsCleanly() throws Exception {
        String rendered = readResource("db/supabase/init_roles.sql")
                .replace("${service_role}", "service_role")
                .replace("${authenticated_role}", "authenticated")
                .replace("${anon_role}", "anon")
                .replace("${db_user}", "demo_user");

        DatabaseInitService service = new DatabaseInitService(null, null, null, null, null);
        List<String> statements = service.splitSqlStatements(rendered);

        assertThat(statements).noneMatch(stmt -> stmt.equals("ALTER ROLE service_role BYPASSRLS;"));
        assertThat(statements)
                .filteredOn(stmt -> stmt.startsWith("DO $$") && stmt.contains("rolbypassrls"))
                .hasSize(1)
                .allSatisfy(stmt -> assertThat(stmt)
                        .contains("ALTER ROLE service_role BYPASSRLS;")
                        .endsWith("$$;"));
        assertThat(statements).contains(
                "GRANT USAGE ON SCHEMA auth TO authenticated;",
                "GRANT service_role TO demo_user;",
                "DROP EVENT TRIGGER IF EXISTS pgrst_watch;"
        );
        assertThat(statements)
                .filteredOn(stmt -> stmt.startsWith("CREATE EVENT TRIGGER pgrst_watch"))
                .hasSize(1);
    }

    private static String readResource(String path) throws Exception {
        ClassPathResource resource = new ClassPathResource(path);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }
}
