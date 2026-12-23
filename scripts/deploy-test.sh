#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION_FILE=".build-number"
CURRENT=0
[ -f "$VERSION_FILE" ] && CURRENT=$(cat "$VERSION_FILE")
NEXT=$((CURRENT + 1))
echo "$NEXT" > "$VERSION_FILE"

REGISTRY="${REGISTRY:-localhost:5000}"

echo ">> Building order-app:$NEXT"
docker build -t "order-app:$NEXT" -t "order-app:latest" .

echo ">> Registry'ye push ediliyor: $REGISTRY/order-app:$NEXT"
docker tag "order-app:$NEXT" "$REGISTRY/order-app:$NEXT"
docker push "$REGISTRY/order-app:$NEXT"

echo ">> Test ortamına (port 8080) deploy ediliyor - version $NEXT (registry'den pull)"
docker pull "$REGISTRY/order-app:$NEXT"
IMAGE_TAG="$NEXT" REGISTRY="$REGISTRY" docker compose -f docker-compose.yml -f docker-compose.test.yml --env-file .env.test -p order-test up -d

echo ">> Test ortamı ayakta: http://localhost:8080 (version $NEXT)"
echo ">> Onaylandıysa prod'a almak için: ./scripts/deploy-prod.sh $NEXT"
