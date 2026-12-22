# Ferizy Dock Ship Sync

Reference implementation for one-way synchronization of `Core_ticketing.dock_ship` from the online/cloud database to one local server per harbor.

## Architecture

```text
Cloud DB + Outbox -> Cloud Publisher -> TIBCO EMS queue per harbor
                                           |
             +-----------------------------+-----------------------------+
             v                             v                             v
       Harbor A queue                Harbor B queue                Harbor C queue
       Local Consumer A              Local Consumer B              Local Consumer C
       Local DB A                    Local DB B                    Local DB C
```

The repository contains three Maven modules:

- `shared-contract`: versioned JSON event contract shared by both applications.
- `cloud-publisher`: polls `dock_ship` changes by `(updated_at, id)` checkpoint into `integration_outbox`, claims transactional outbox records, and publishes persistent JMS messages.
- `local-consumer`: validates the destination harbor, deduplicates through an inbox, and upserts `dock_ship` locally.

Publisher and consumer are separate deployable applications. Every harbor deploys the same consumer artifact with different `SITE_BRANCH_ID`, `SITE_HARBOR_ID`, and queue configuration.

## Prerequisites

- Java 17
- Maven 3.9+
- MySQL/MariaDB
- A Jakarta JMS-compatible connection factory supplied through JNDI
- TIBCO EMS Jakarta client libraries in the deployment environment

The repository intentionally does not commit proprietary TIBCO EMS JAR files. In production, expose the vendor `ConnectionFactory` through JNDI and run both `cloud-publisher` and `local-consumer` with `PropertiesLauncher` pointing `-Dloader.path=lib/` to a directory containing the TIBCO EMS Jakarta client JARs. Always start the JVM with `-Duser.timezone=Asia/Jakarta`: both applications refuse to start when the JVM time zone differs from `sync.expected-time-zone` (`SYNC_EXPECTED_TIME_ZONE`, default `Asia/Jakarta`). The application only depends on standard Jakarta JMS APIs.

## Build

```bash
mvn clean verify
```

## Tests

`mvn clean verify` runs unit tests and integration tests. The integration tests (`*IntegrationTest`) start MySQL 8 and ActiveMQ Artemis through Testcontainers, so Docker must be running. Artemis stands in for TIBCO EMS: both are reached through Jakarta JMS and JNDI, so the application code is unchanged.

Without a local JDK 17, run the whole build inside Docker from the repository root. PowerShell:

```powershell
docker run --rm -v //var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -v "${PWD}:/workspace" -v "$env:USERPROFILE\.m2\repository:/root/.m2/repository" -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

macOS / Linux:

```bash
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -v "$PWD:/workspace" -v "$HOME/.m2/repository:/root/.m2/repository" -w /workspace maven:3.9.9-eclipse-temurin-17 mvn -B clean verify
```

The `dock_ship` DDL used by the tests (`src/test/resources/test-dock-ship-schema.sql`) is the `dock_ship` DDL taken from the ASDP dev database (MariaDB 10.4.24, 2026-12-21). Refresh it when the dev DDL changes.

## Database migrations

- Cloud: `cloud-publisher/src/main/resources/db/migration/V1__create_integration_outbox.sql`, `V2__add_outbox_processing_started_at.sql`, `V3__create_integration_poll_checkpoint.sql`, `V4__add_dock_ship_updated_at_index.sql` (coordinate V4 with DBA), `V5__create_integration_poll_error.sql`
- Local: `local-consumer/src/main/resources/db/migration/V1__create_integration_inbox.sql`, `V2__add_sync_state_and_inbox_error.sql`

Apply the scripts with the organization's migration mechanism before starting the applications.

Panduan pemasangan cloud dan setiap server pelabuhan tersedia di [`docs/DEPLOYMENT.md`](docs/DEPLOYMENT.md). Contoh payload lengkap tersedia di [`docs/EVENT_EXAMPLE.json`](docs/EVENT_EXAMPLE.json).

Panduan lengkap: [`docs/SETUP.md`](docs/SETUP.md) (tatacara setup end-to-end) dan [`docs/MANUAL-TEST.md`](docs/MANUAL-TEST.md) (tatacara uji manual: lokal, end-to-end, sampai staging).

## Important design decisions

- Change capture: by default `cloud-publisher` polls `dock_ship` on two streams, each with its own keyset checkpoint stored in `integration_poll_checkpoint`: `dock_ship` reads `(updated_at, id)`, and `dock_ship_created` reads `(created_at, id)` for rows whose `updated_at` is still NULL. Checkpoints are locked with `SELECT ... FOR UPDATE` so multiple publisher instances do not duplicate events, deferring rows newer than `NOW() - POLLER_LAG_SECONDS` and skipping rows missing `branch_id`/`harbor_id`.
- Unmappable rows: a `dock_ship` row whose content cannot be mapped to an event (for example `branch_id` outside the Integer range) is recorded in `integration_poll_error` and skipped, and the checkpoint still advances. Other failures (outbox or checkpoint SQL, lost connection) roll back the whole batch.
- Synchronization is cloud-to-local only.
- Each harbor has a dedicated persistent queue.
- `dock_ship.id` is a `VARCHAR(100)` and is never mapped to a number.
- Transport is at-least-once; inbox deduplication provides effectively-once database updates.
- Ordering: events are compared by `source_updated_at`, with `occurred_at` (microsecond precision) as the tie-breaker, against the last applied version in `integration_sync_state`. That row is locked (`SELECT ... FOR UPDATE`) so parallel consumers process the same `dock_ship.id` one at a time. A monotonic `sync_version BIGINT` is still recommended because `occurred_at` depends on the publisher clocks.
- Events that can never succeed (invalid JSON, unsupported schema, other harbor) are recorded as `REJECTED` in `integration_inbox`, forwarded to `DOCK_SHIP_ERROR_QUEUE` when configured, and acknowledged instead of being redelivered forever. Database and JMS failures are still retried through redelivery.
- Outbox rows stuck in `PROCESSING` longer than `PUBLISHER_PROCESSING_TIMEOUT_SECONDS` (default 300) are moved back to `RETRY`.
- `id_pkk` and `manifest_document_url` are protected from accidental null overwrite.
- The physical column name `tootlip` is preserved exactly as defined in the current DDL.

## Local consumer deployment example

```text
SITE_BRANCH_ID=1
SITE_HARBOR_ID=10
# Queue utama otomatis menjadi FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010
DOCK_SHIP_ERROR_QUEUE=FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010   # optional
SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3306/Core_ticketing
SPRING_DATASOURCE_USERNAME=...
SPRING_DATASOURCE_PASSWORD=...
JMS_JNDI_INITIAL_CONTEXT_FACTORY=...
JMS_JNDI_PROVIDER_URL=...
JMS_JNDI_CONNECTION_FACTORY=...
```

## Integration point in the online application

The online business transaction must update `dock_ship` and insert an outbox row in the same database transaction. Call `DockShipOutboxService.enqueueCurrentState(id, eventType)` from that transaction after updating the row.

```java
@Transactional
public void updateDockShip(DockShipCommand command) {
    dockShipBusinessRepository.update(command);
    dockShipOutboxService.enqueueCurrentState(command.id(), DockShipEventType.UPSERT);
}
```

Do not let each local server query the cloud database directly. The cloud publishes one event to the queue belonging to the row's `branch_id` and `harbor_id`; only the consumer configured for that site accepts it.
