#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${1:-}"
if [ -z "$VERSION" ]; then
  echo "Kullanım: ./scripts/deploy-prod.sh <version>"
  echo "Mevcut image versiyonları:"
  docker images order-app --format '  - {{.Tag}}' | grep -v latest || true
  exit 1
fi

if ! docker image inspect "order-app:$VERSION" >/dev/null 2>&1; then
  echo "Hata: order-app:$VERSION image'ı yerelde yok. Önce test ortamında build edilmiş olmalı (./scripts/deploy-test.sh)."
  exit 1
fi

echo ">> Prod'a (port 8081) deploy ediliyor: order-app:$VERSION"
IMAGE_TAG="$VERSION" docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.prod -p order-prod up -d

echo ">> Prod ayakta: http://localhost:8081 (version $VERSION)"
