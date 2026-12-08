package com.opalzora.liveview.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Scheduling exists only while streaming is enabled; with the default (off) the application runs no background job. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "liveview.streaming.enabled", havingValue = "true")
public class StreamingScheduling {
}
