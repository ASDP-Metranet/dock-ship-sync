package com.asdp.ferizy.dockshipsync.cloud.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnExpression("${sync.scheduling.enabled:true} and !${sync.resync.enabled:false}")
public class SchedulingConfig {
}
