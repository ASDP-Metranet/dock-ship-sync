package com.asdp.ferizy.dockshipsync.local;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jms.annotation.EnableJms;
@EnableJms @SpringBootApplication @EnableConfigurationProperties(SiteProperties.class)
public class LocalConsumerApplication { public static void main(String[] args){SpringApplication.run(LocalConsumerApplication.class,args);} }
