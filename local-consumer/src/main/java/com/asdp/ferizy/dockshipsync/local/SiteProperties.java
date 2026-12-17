package com.asdp.ferizy.dockshipsync.local;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("site")
public record SiteProperties(Integer branchId,Integer harborId) {}
