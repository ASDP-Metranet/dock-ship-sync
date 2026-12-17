package com.asdp.ferizy.dockshipsync.cloud;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class CloudPublisherApplication {
    public static void main(String[] args) { SpringApplication.run(CloudPublisherApplication.class, args); }
}
