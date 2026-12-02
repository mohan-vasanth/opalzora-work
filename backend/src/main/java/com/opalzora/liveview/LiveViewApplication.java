package com.opalzora.liveview;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class LiveViewApplication {

    public static void main(String[] args) {
        SpringApplication.run(LiveViewApplication.class, args);
    }
}
