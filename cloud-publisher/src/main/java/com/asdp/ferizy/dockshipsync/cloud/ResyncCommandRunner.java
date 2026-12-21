package com.asdp.ferizy.dockshipsync.cloud;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Menjalankan resync dalam mode CLI (--sync.resync.enabled=true) lalu keluar dengan exit code 0 (sukses) atau 1 (gagal).
 */
@Component
@ConditionalOnProperty(prefix = "sync.resync", name = "enabled", havingValue = "true")
public class ResyncCommandRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ResyncCommandRunner.class);

    private final ConfigurableApplicationContext context;
    private final DockShipResyncService resyncService;
    private final String dockShipId;
    private final String branchIdRaw;
    private final String harborIdRaw;
    private final String updatedSinceRaw;

    public ResyncCommandRunner(
            ConfigurableApplicationContext context,
            DockShipResyncService resyncService,
            @Value("${sync.resync.dock-ship-id:}") String dockShipId,
            @Value("${sync.resync.branch-id:}") String branchIdRaw,
            @Value("${sync.resync.harbor-id:}") String harborIdRaw,
            @Value("${sync.resync.updated-since:}") String updatedSinceRaw) {
        this.context = context;
        this.resyncService = resyncService;
        this.dockShipId = dockShipId;
        this.branchIdRaw = branchIdRaw;
        this.harborIdRaw = harborIdRaw;
        this.updatedSinceRaw = updatedSinceRaw;
    }

    @Override
    public void run(ApplicationArguments args) {
        int exitCode = execute();
        System.exit(SpringApplication.exit(context, () -> exitCode));
    }

    int execute() {
        try {
            ResyncRequest request = new ResyncRequest(
                    blankToNull(dockShipId),
                    parseInteger(branchIdRaw, "sync.resync.branch-id"),
                    parseInteger(harborIdRaw, "sync.resync.harbor-id"),
                    parseDateTime(updatedSinceRaw));
            int count = resyncService.resync(request);
            log.info("Resync selesai: {} event dibuat", count);
            return 0;
        } catch (Exception e) {
            log.error("Resync gagal: {}", e.getMessage(), e);
            return 1;
        }
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static Integer parseInteger(String value, String propertyName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Nilai " + propertyName + " harus berupa angka: " + value, e);
        }
    }

    private static LocalDateTime parseDateTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "Format sync.resync.updated-since harus ISO yyyy-MM-ddTHH:mm:ss: " + value, e);
        }
    }
}
