#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${1:-}"
REGISTRY="${REGISTRY:-localhost:5000}"

if [ -z "$VERSION" ]; then
  echo "Kullanım: ./scripts/deploy-prod.sh <version>"
  exit 1
fi

echo ">> Registry'den çekiliyor: $REGISTRY/order-app:$VERSION"
if ! docker pull "$REGISTRY/order-app:$VERSION"; then
  echo "Hata: $REGISTRY/order-app:$VERSION registry'de bulunamadı. Önce ./scripts/deploy-test.sh ile build+push edilmiş olmalı."
  exit 1
fi

echo ">> Prod'a (port 8081) deploy ediliyor: order-app:$VERSION"
IMAGE_TAG="$VERSION" REGISTRY="$REGISTRY" docker compose -f docker-compose.yml -f docker-compose.prod.yml --env-file .env.prod -p order-prod up -d

echo ">> Prod ayakta: http://localhost:8081 (version $VERSION)"
