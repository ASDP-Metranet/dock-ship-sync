#!/bin/bash
# Menjalankan satu aplikasi Spring Boot di dalam container maven, dari direktori modulnya.
# Pemakaian: run-app.sh publisher|consumer
set -eu
which_app="$1"

export SPRING_DATASOURCE_USERNAME=root
export SPRING_DATASOURCE_PASSWORD=pw
export JMS_JNDI_INITIAL_CONTEXT_FACTORY=org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory
export JMS_JNDI_PROVIDER_URL="tcp://host.docker.internal:61616"
export JMS_JNDI_CONNECTION_FACTORY=ConnectionFactory

if [ "$which_app" = "publisher" ]; then
  export SPRING_DATASOURCE_URL="jdbc:mysql://host.docker.internal:3307/Core_ticketing"
  export PUBLISHER_DELAY_MS=1000
  cd /workspace/cloud-publisher
  exec mvn -o -B spring-boot:run -Dspring-boot.run.useTestClasspath=true -Dspring-boot.run.jvmArguments=-Duser.timezone=Asia/Jakarta
else
  export SPRING_DATASOURCE_URL="jdbc:mysql://host.docker.internal:3308/Core_ticketing"
  export SITE_BRANCH_ID=1
  export SITE_HARBOR_ID=10
  export DOCK_SHIP_ERROR_QUEUE="FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010"
  export DOCK_SHIP_LISTENER_CONCURRENCY=4-4
  cd /workspace/local-consumer
  exec mvn -o -B spring-boot:run -Dspring-boot.run.useTestClasspath=true -Dspring-boot.run.jvmArguments=-Duser.timezone=Asia/Jakarta
fi
