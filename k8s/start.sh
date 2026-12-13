#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
minikube start -p rack08 --driver=docker --memory=3000 --cpus=3
for image in rabbitmq:4-management-alpine rack08-{config,identity,supplier,orders,delivery,gateway}:local; do
  minikube -p rack08 image load "$image" --daemon
done
python3 k8s/deploy.py | kubectl --context=rack08 apply -f -
kubectl --context=rack08 -n rack08 wait --for=condition=available deployment --all --timeout=240s
kubectl --context=rack08 -n rack08 get pods
