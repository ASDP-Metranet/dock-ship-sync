#!/bin/bash
# Hentikan dan hapus seluruh container uji dock-ship-sync.
docker rm -f dss-apps dss-mysql-cloud dss-mysql-local dss-artemis 2>/dev/null
echo "container uji dihentikan"
