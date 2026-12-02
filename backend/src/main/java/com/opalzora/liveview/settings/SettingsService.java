package com.opalzora.liveview.settings;

import com.opalzora.liveview.config.AppProperties;
import com.opalzora.liveview.project.ProjectDtos.Contact;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Company settings stored in liveview.app_settings (editable in the admin Settings screen, Phase 7). */
@Service
public class SettingsService {

    static final String CONTACT_KEY = "company_contact";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AppProperties.Contact fallback;

    public SettingsService(JdbcClient jdbc, JsonMapper json, AppProperties props) {
        this.jdbc = jdbc;
        this.json = json;
        this.fallback = props.contact();
    }

    public Contact contact() {
        return jdbc.sql("select value::text from liveview.app_settings where key = :k")
                .param("k", CONTACT_KEY)
                .query(String.class)
                .optional()
                .map(v -> json.readValue(v, new TypeReference<Map<String, String>>() {}))
                .map(m -> new Contact(m.getOrDefault("phone", fallback.phone()), m.getOrDefault("address", fallback.address())))
                .orElseGet(() -> new Contact(fallback.phone(), fallback.address()));
    }
}
